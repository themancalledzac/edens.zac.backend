package edens.zac.portfolio.backend.controller.prod;

import edens.zac.portfolio.backend.entity.CollectionEntity;
import edens.zac.portfolio.backend.entity.ContentImageEntity;
import edens.zac.portfolio.backend.model.DownloadResolution;
import edens.zac.portfolio.backend.services.CollectionService;
import edens.zac.portfolio.backend.services.ContentService;
import edens.zac.portfolio.backend.services.DownloadAccessService;
import edens.zac.portfolio.backend.services.DownloadUrlService;
import jakarta.servlet.http.HttpServletRequest;
import java.io.IOException;
import java.net.URI;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Authenticated download endpoints for client galleries. Instead of streaming bytes through the
 * response, these authorize the request and then <strong>302-redirect to a short-lived S3 presigned
 * URL</strong>, so the browser pulls the actual file straight from S3.
 *
 * <p>This is deliberate: the frontend runs on AWS Amplify Web Compute, whose Next.js BFF caps any
 * proxied HTTP response at 5.72 MB. A full-resolution image or a multi-image ZIP exceeds that and
 * is killed at the CloudFront/compute layer (the client-reported {@code 413 Content Too Large}).
 * The redirect body is a few hundred bytes — it passes the cap — and the presigned URL the browser
 * then follows hits S3 directly, which has no such limit. See {@link DownloadUrlService}.
 *
 * <p>Who may download is decided by {@link DownloadAccessService} for every image served.
 *
 * <p>Endpoints:
 *
 * <ul>
 *   <li>{@code GET /api/read/content/images/{id}/download?format=web|original} — single image
 *   <li>{@code GET /api/read/collections/{slug}/download?format=web|original} — ZIP of the
 *       collection
 *   <li>{@code GET /api/read/collections/{slug}/download?...&imageIds=1,2,3} — ZIP of the selected
 *       subset (a single selected image redirects straight to that image, no ZIP)
 * </ul>
 */
@Slf4j
@RequiredArgsConstructor
@RestController
@RequestMapping("/api/read")
public class ContentDownloadControllerProd {

  private final CollectionService collectionService;
  private final ContentService contentService;
  private final DownloadAccessService downloadAccessService;
  private final DownloadUrlService downloadUrlService;

  /**
   * Redirect to a presigned URL for one image.
   *
   * @return {@code 302} to the presigned URL, or {@code 401} when the caller has no right to it
   */
  @GetMapping("/content/images/{id}/download")
  public ResponseEntity<Void> downloadImage(
      @PathVariable Long id,
      @RequestParam(defaultValue = "web") String format,
      HttpServletRequest request) {

    if (!downloadAccessService.canDownloadImage(id, request)) {
      log.warn("Unauthorized image download (id={})", id);
      return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
    }

    DownloadResolution resolution = contentService.resolveImageDownload(id, format);
    URI url =
        downloadUrlService.presignObject(
            resolution.s3Key(), resolution.contentType(), resolution.filename());
    return ResponseEntity.status(HttpStatus.FOUND).location(url).build();
  }

  /**
   * Redirect to a presigned URL for a collection download: a ZIP of the collection, or -- when
   * exactly one image resolves -- that image on its own.
   *
   * <p>The slug passes the same visibility rule as the read path, every requested id must belong to
   * the collection, and the caller needs a download right on every image served. A subset ZIP gets
   * a {@code -selection-<count>} suffix so it does not share a name with the full ZIP.
   *
   * @return {@code 302} to the presigned URL, {@code 401} when any image is not downloadable, or
   *     {@code 404} for a hidden slug, a foreign image id, or nothing to serve
   * @throws IOException when building or uploading the ZIP fails
   */
  @GetMapping("/collections/{slug}/download")
  public ResponseEntity<Void> downloadCollection(
      @PathVariable String slug,
      @RequestParam(defaultValue = "web") String format,
      @RequestParam(required = false) List<Long> imageIds,
      HttpServletRequest request)
      throws IOException {

    CollectionEntity collection = collectionService.findViewableEntityBySlug(slug);
    List<Long> memberIds =
        contentService.findImagesForCollection(collection.getId()).stream()
            .map(ContentImageEntity::getId)
            .toList();

    boolean isSubset = imageIds != null && !imageIds.isEmpty();
    Set<Long> served = new HashSet<>(isSubset ? imageIds : memberIds);
    if (isSubset && !memberIds.containsAll(served)) {
      log.warn("Collection download asked for images outside the collection (slug={})", slug);
      return ResponseEntity.notFound().build();
    }
    if (served.isEmpty()) {
      return ResponseEntity.notFound().build();
    }
    if (!downloadAccessService.canDownloadImages(served, request)) {
      log.warn("Unauthorized collection download (slug={})", slug);
      return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
    }

    List<DownloadResolution> entries =
        contentService.resolveCollectionDownloadEntries(collection.getId(), format, imageIds);

    if (entries.isEmpty()) {
      return ResponseEntity.notFound().build();
    }

    URI url;
    if (entries.size() == 1) {
      DownloadResolution only = entries.get(0);
      url = downloadUrlService.presignObject(only.s3Key(), only.contentType(), only.filename());
    } else {
      String zipName =
          contentService.collectionZipFilename(collection.getSlug(), collection.getId());
      if (isSubset) {
        zipName = zipName.replaceFirst("\\.zip$", "-selection-" + imageIds.size() + ".zip");
      }
      url = downloadUrlService.zipToS3AndPresign(entries, zipName);
    }

    log.info("Redirected download (slug={}, format={}, count={})", slug, format, entries.size());
    return ResponseEntity.status(HttpStatus.FOUND).location(url).build();
  }
}
