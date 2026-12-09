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
import java.util.stream.Collectors;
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
 * Download routes. Each one checks the caller's right with {@link DownloadAccessService}, then
 * 302-redirects to a short-lived S3 presigned URL, so the file never passes through this server or
 * the CDN.
 *
 * <ul>
 *   <li>{@code GET /api/read/content/images/{id}/download?format=web|original} -- one image
 *   <li>{@code GET /api/read/collections/{slug}/download?format=web|original} -- ZIP of the
 *       collection
 *   <li>{@code GET /api/read/collections/{slug}/download?...&imageIds=1,2,3} -- ZIP of the selected
 *       images (one selected image redirects straight to that image)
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
      log.debug("Refused image download (id={})", id);
      return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
    }

    DownloadResolution resolution = contentService.resolveImageDownload(id, format);
    URI url =
        downloadUrlService.presignObject(
            resolution.s3Key(), resolution.contentType(), resolution.filename());
    return ResponseEntity.status(HttpStatus.FOUND).location(url).build();
  }

  /**
   * Redirect to a presigned URL for a collection download: a ZIP of the collection's visible
   * images, or of the selected ones. When exactly one image resolves, redirect to that image
   * instead.
   *
   * <p>The caller's right on the collection is checked before anything about its images is
   * answered, so a caller without one gets {@code 401} whether an id is a member, a foreign id, or
   * the collection is empty. The selection ZIP is named by the number of files it holds.
   *
   * @return {@code 302} to the presigned URL; {@code 401} without a right on the collection or on
   *     any image served; {@code 404} for a hidden slug, a selected id that is not a visible
   *     member, or nothing to serve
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
    if (!downloadAccessService.canDownloadCollection(collection, request)) {
      log.debug("Refused collection download (slug={})", slug);
      return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
    }

    List<ContentImageEntity> served = contentService.findImagesForCollection(collection.getId());
    boolean isSubset = imageIds != null && !imageIds.isEmpty();
    if (isSubset) {
      Set<Long> wanted = new HashSet<>(imageIds);
      Set<Long> memberIds =
          served.stream().map(ContentImageEntity::getId).collect(Collectors.toSet());
      if (!memberIds.containsAll(wanted)) {
        log.debug("Collection download asked for images outside the collection (slug={})", slug);
        return ResponseEntity.notFound().build();
      }
      served = served.stream().filter(image -> wanted.contains(image.getId())).toList();
    }
    if (served.isEmpty()) {
      return ResponseEntity.notFound().build();
    }
    Set<Long> servedIds =
        served.stream().map(ContentImageEntity::getId).collect(Collectors.toSet());
    if (!downloadAccessService.canDownloadImages(servedIds, request)) {
      log.debug("Refused collection download of some images (slug={})", slug);
      return ResponseEntity.status(HttpStatus.UNAUTHORIZED).build();
    }

    List<DownloadResolution> entries =
        contentService.resolveCollectionDownloadEntries(served, format);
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
        zipName = zipName.replaceFirst("\\.zip$", "-selection-" + entries.size() + ".zip");
      }
      url = downloadUrlService.zipToS3AndPresign(entries, zipName);
    }

    log.info("Redirected download (slug={}, format={}, count={})", slug, format, entries.size());
    return ResponseEntity.status(HttpStatus.FOUND).location(url).build();
  }
}
