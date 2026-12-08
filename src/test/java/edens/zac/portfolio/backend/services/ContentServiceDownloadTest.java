package edens.zac.portfolio.backend.services;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import edens.zac.portfolio.backend.config.ResourceNotFoundException;
import edens.zac.portfolio.backend.dao.CollectionRepository;
import edens.zac.portfolio.backend.dao.ContentRepository;
import edens.zac.portfolio.backend.dao.LocationRepository;
import edens.zac.portfolio.backend.dao.PersonRepository;
import edens.zac.portfolio.backend.dao.TagRepository;
import edens.zac.portfolio.backend.entity.CollectionContentEntity;
import edens.zac.portfolio.backend.entity.ContentImageEntity;
import edens.zac.portfolio.backend.model.DownloadResolution;
import edens.zac.portfolio.backend.services.validator.ContentImageUpdateValidator;
import edens.zac.portfolio.backend.services.validator.ContentValidator;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.util.ReflectionTestUtils;

/**
 * Unit tests for download-resolution logic that lives on {@link ContentService}: format validation,
 * imageUrlOriginal/imageUrlWeb selection, MIME/extension decisions, and the per-image fallback
 * applied to the collection ZIP. Controller-level concerns (auth, S3 streaming, exception-to-status
 * mapping) are tested separately in {@code ContentDownloadControllerProdTest}.
 */
@ExtendWith(MockitoExtension.class)
class ContentServiceDownloadTest {

  private static final String CLOUDFRONT_DOMAIN = "cdn.example.com";

  @Mock private TagRepository tagRepository;
  @Mock private ContentRepository contentRepository;
  @Mock private CollectionRepository collectionRepository;
  @Mock private PersonRepository personRepository;
  @Mock private LocationRepository locationRepository;
  @Mock private ContentMutationUtil contentMutationUtil;
  @Mock private ContentModelConverter contentModelConverter;
  @Mock private ImageProcessingService imageProcessingService;
  @Mock private ContentImageUpdateValidator contentImageUpdateValidator;
  @Mock private ContentValidator contentValidator;
  @Mock private MetadataService metadataService;

  @InjectMocks private ContentService service;

  @BeforeEach
  void setUp() {
    ReflectionTestUtils.setField(service, "cloudfrontDomain", CLOUDFRONT_DOMAIN);
  }

  private static ContentImageEntity image(Long id, String filename, String webSuffix) {
    return ContentImageEntity.builder()
        .id(id)
        .imageUrlWeb("https://" + CLOUDFRONT_DOMAIN + "/Image/Web/2025/01/" + webSuffix)
        .originalFilename(filename)
        .build();
  }

  private static ContentImageEntity imageWithOriginal(
      Long id, String filename, String webSuffix, String origSuffix) {
    return ContentImageEntity.builder()
        .id(id)
        .imageUrlWeb("https://" + CLOUDFRONT_DOMAIN + "/Image/Web/2025/01/" + webSuffix)
        .imageUrlOriginal("https://" + CLOUDFRONT_DOMAIN + "/Image/Original/2025/01/" + origSuffix)
        .originalFilename(filename)
        .build();
  }

  @Nested
  class ResolveImageDownload {

    @Test
    void web_returnsWebpResolution() {
      ContentImageEntity img = image(10L, "smith-001.jpg", "smith-001.webp");
      when(contentRepository.findImageById(10L)).thenReturn(Optional.of(img));

      DownloadResolution res = service.resolveImageDownload(10L, "web");

      assertThat(res.s3Key()).isEqualTo("Image/Web/2025/01/smith-001.webp");
      assertThat(res.contentType()).isEqualTo("image/webp");
      assertThat(res.filename()).endsWith(".webp");
    }

    @Test
    void original_withOriginalUrl_returnsJpegResolution() {
      ContentImageEntity img =
          imageWithOriginal(10L, "smith-001.jpg", "smith-001.webp", "smith-001.jpg");
      when(contentRepository.findImageById(10L)).thenReturn(Optional.of(img));

      DownloadResolution res = service.resolveImageDownload(10L, "original");

      assertThat(res.s3Key()).isEqualTo("Image/Original/2025/01/smith-001.jpg");
      assertThat(res.contentType()).isEqualTo("image/jpeg");
      assertThat(res.filename()).endsWith(".jpg");
    }

    @Test
    void original_caseInsensitive_acceptsORIGINAL() {
      ContentImageEntity img =
          imageWithOriginal(10L, "smith-001.jpg", "smith-001.webp", "smith-001.jpg");
      when(contentRepository.findImageById(10L)).thenReturn(Optional.of(img));

      DownloadResolution res = service.resolveImageDownload(10L, "ORIGINAL");

      assertThat(res.contentType()).isEqualTo("image/jpeg");
    }

    @Test
    void original_noOriginalUrl_throwsResourceNotFound() {
      ContentImageEntity img = image(10L, "smith-001.jpg", "smith-001.webp");
      when(contentRepository.findImageById(10L)).thenReturn(Optional.of(img));

      assertThatThrownBy(() -> service.resolveImageDownload(10L, "original"))
          .isInstanceOf(ResourceNotFoundException.class)
          .hasMessageContaining("No original available");
    }

    @Test
    void unsupportedFormat_throwsIllegalArgument() {
      assertThatThrownBy(() -> service.resolveImageDownload(10L, "raw"))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("Unsupported download format");
    }

    /**
     * The entity's {@code @NotNull} on {@code imageUrlWeb} fires only on write, so a legacy row can
     * still hold a null. The service must surface that as a 404 rather than NPE.
     */
    @Test
    void web_nullImageUrlWeb_throwsNotFound() {
      ContentImageEntity img =
          ContentImageEntity.builder().id(10L).originalFilename("x.jpg").build();
      when(contentRepository.findImageById(10L)).thenReturn(Optional.of(img));

      assertThatThrownBy(() -> service.resolveImageDownload(10L, "web"))
          .isInstanceOf(ResourceNotFoundException.class)
          .hasMessage("No downloadable file for image 10");
    }

    /**
     * The image exists but its {@code imageUrlWeb} points at a different CloudFront domain, so the
     * extractor returns null. That must surface as a 404, not as a stream of a bogus S3 key.
     */
    @Test
    void webUrlMatchesNonConfiguredDomain_throwsNotFound() {
      ContentImageEntity img =
          ContentImageEntity.builder()
              .id(10L)
              .imageUrlWeb("https://other-cdn.example.com/Image/Web/2025/01/x.webp")
              .originalFilename("x.jpg")
              .build();
      when(contentRepository.findImageById(10L)).thenReturn(Optional.of(img));

      assertThatThrownBy(() -> service.resolveImageDownload(10L, "web"))
          .isInstanceOf(ResourceNotFoundException.class)
          .hasMessage("No downloadable file for image 10");
    }
  }

  @Nested
  class FindImagesForCollection {

    private CollectionContentEntity row(Long contentId, boolean visible) {
      return CollectionContentEntity.builder()
          .collectionId(1L)
          .contentId(contentId)
          .visible(visible)
          .build();
    }

    @Test
    void returnsImagesInCollectionOrder() {
      when(collectionRepository.findContentByCollectionIdOrderByOrderIndex(1L))
          .thenReturn(List.of(row(3L, true), row(1L, true)));
      when(contentRepository.findImagesByIds(List.of(3L, 1L)))
          .thenReturn(
              List.of(image(1L, "first.jpg", "first.webp"), image(3L, "third.jpg", "third.webp")));

      assertThat(service.findImagesForCollection(1L))
          .extracting(ContentImageEntity::getId)
          .containsExactly(3L, 1L);
    }

    @Test
    void leavesOutHiddenMemberships() {
      when(collectionRepository.findContentByCollectionIdOrderByOrderIndex(1L))
          .thenReturn(List.of(row(1L, true), row(2L, false)));
      when(contentRepository.findImagesByIds(List.of(1L)))
          .thenReturn(List.of(image(1L, "first.jpg", "first.webp")));

      assertThat(service.findImagesForCollection(1L))
          .extracting(ContentImageEntity::getId)
          .containsExactly(1L);
    }

    @Test
    void onlyHiddenMemberships_returnsEmptyWithoutLoadingImages() {
      when(collectionRepository.findContentByCollectionIdOrderByOrderIndex(1L))
          .thenReturn(List.of(row(2L, false)));

      assertThat(service.findImagesForCollection(1L)).isEmpty();
      verify(contentRepository, never()).findImagesByIds(any());
    }
  }

  @Nested
  class ResolveCollectionDownloadEntries {

    @Test
    void web_returnsAllWebpEntries() {
      List<DownloadResolution> entries =
          service.resolveCollectionDownloadEntries(
              List.of(
                  image(10L, "first.jpg", "first.webp"), image(11L, "second.jpg", "second.webp")),
              "web");

      assertThat(entries).hasSize(2);
      assertThat(entries).allMatch(e -> e.filename().endsWith(".webp"));
      assertThat(entries).allMatch(e -> e.contentType().equals("image/webp"));
    }

    @Test
    void original_allHaveOriginals_returnsAllJpgEntries() {
      List<DownloadResolution> entries =
          service.resolveCollectionDownloadEntries(
              List.of(
                  imageWithOriginal(10L, "first.jpg", "first.webp", "first.jpg"),
                  imageWithOriginal(11L, "second.jpg", "second.webp", "second.jpg")),
              "original");

      assertThat(entries).hasSize(2);
      assertThat(entries).allMatch(e -> e.filename().endsWith(".jpg"));
      assertThat(entries).allMatch(e -> e.contentType().equals("image/jpeg"));
    }

    /**
     * The second image has no {@code imageUrlOriginal}, so it falls back to the web copy while the
     * first still resolves to its original. The fallback is per image, not per request.
     */
    @Test
    void original_someMissingOriginal_fallsBackToWebPerImage() {
      List<DownloadResolution> entries =
          service.resolveCollectionDownloadEntries(
              List.of(
                  imageWithOriginal(10L, "first.jpg", "first.webp", "first.jpg"),
                  image(11L, "second.jpg", "second.webp")),
              "original");

      assertThat(entries).hasSize(2);
      assertThat(entries.get(0).filename()).endsWith(".jpg");
      assertThat(entries.get(0).contentType()).isEqualTo("image/jpeg");
      assertThat(entries.get(1).filename()).endsWith(".webp");
      assertThat(entries.get(1).contentType()).isEqualTo("image/webp");
    }

    @Test
    void noImages_returnsEmptyList() {
      assertThat(service.resolveCollectionDownloadEntries(List.of(), "web")).isEmpty();
    }

    @Test
    void unsupportedFormat_throwsIllegalArgument() {
      assertThatThrownBy(() -> service.resolveCollectionDownloadEntries(List.of(), "raw"))
          .isInstanceOf(IllegalArgumentException.class)
          .hasMessageContaining("Unsupported download format");
    }

    @Test
    void keepsTheOrderGiven() {
      List<DownloadResolution> entries =
          service.resolveCollectionDownloadEntries(
              List.of(image(3L, "third.jpg", "third.webp"), image(1L, "first.jpg", "first.webp")),
              "web");

      assertThat(entries).extracting(DownloadResolution::s3Key).hasSize(2);
      assertThat(entries.get(0).s3Key()).contains("third.webp");
      assertThat(entries.get(1).s3Key()).contains("first.webp");
    }
  }
}
