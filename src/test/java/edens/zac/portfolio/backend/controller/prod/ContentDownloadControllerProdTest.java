package edens.zac.portfolio.backend.controller.prod;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyCollection;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import edens.zac.portfolio.backend.config.GlobalExceptionHandler;
import edens.zac.portfolio.backend.config.ResourceNotFoundException;
import edens.zac.portfolio.backend.entity.CollectionEntity;
import edens.zac.portfolio.backend.entity.ContentImageEntity;
import edens.zac.portfolio.backend.model.DownloadResolution;
import edens.zac.portfolio.backend.services.CollectionService;
import edens.zac.portfolio.backend.services.ContentService;
import edens.zac.portfolio.backend.services.DownloadAccessService;
import edens.zac.portfolio.backend.services.DownloadUrlService;
import edens.zac.portfolio.backend.types.CollectionVisibility;
import java.net.URI;
import java.util.Collection;
import java.util.List;
import java.util.stream.Stream;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * HTTP behavior of the download routes: the single-vs-ZIP branch, the selection filename, and how
 * refusals and service exceptions map to status codes. Who may download is stubbed here and tested
 * in {@code DownloadAccessServiceTest} and {@code DownloadAuthorizationIntegrationTest}.
 */
@ExtendWith(MockitoExtension.class)
class ContentDownloadControllerProdTest {

  private static final URI PRESIGNED = URI.create("https://bucket.s3.amazonaws.com/obj?sig=abc");
  private static final URI ZIP_PRESIGNED =
      URI.create("https://bucket.s3.amazonaws.com/zip?sig=xyz");

  private MockMvc mockMvc;

  @Mock private CollectionService collectionService;
  @Mock private ContentService contentService;
  @Mock private DownloadAccessService downloadAccessService;
  @Mock private DownloadUrlService downloadUrlService;

  @InjectMocks private ContentDownloadControllerProd controller;

  @BeforeEach
  void setUp() {
    mockMvc =
        MockMvcBuilders.standaloneSetup(controller)
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();
  }

  private static DownloadResolution webResolution(String filename) {
    return new DownloadResolution("Image/Web/2025/01/" + filename, "image/webp", filename);
  }

  private static DownloadResolution jpegResolution(String filename) {
    return new DownloadResolution("Image/Original/2025/01/" + filename, "image/jpeg", filename);
  }

  private static CollectionEntity gallery() {
    return CollectionEntity.builder()
        .id(1L)
        .title("Smith Wedding")
        .slug("smith-wedding")
        .visibility(CollectionVisibility.UNLISTED)
        .galleryPassword("sunshine")
        .build();
  }

  private static List<ContentImageEntity> images(Long... ids) {
    return Stream.of(ids)
        .map(id -> (ContentImageEntity) ContentImageEntity.builder().id(id).build())
        .toList();
  }

  @Nested
  class ImageDownload {

    @Test
    void allowed_redirectsToPresignedUrl() throws Exception {
      when(downloadAccessService.canDownloadImage(eq(10L), any())).thenReturn(true);
      when(contentService.resolveImageDownload(10L, "web"))
          .thenReturn(webResolution("smith-001.webp"));
      when(downloadUrlService.presignObject(
              "Image/Web/2025/01/smith-001.webp", "image/webp", "smith-001.webp"))
          .thenReturn(PRESIGNED);

      mockMvc
          .perform(get("/api/read/content/images/10/download"))
          .andExpect(status().isFound())
          .andExpect(header().string("Location", PRESIGNED.toString()));
    }

    @Test
    void formatOriginal_redirectsWithJpegResolution() throws Exception {
      when(downloadAccessService.canDownloadImage(eq(10L), any())).thenReturn(true);
      when(contentService.resolveImageDownload(10L, "original"))
          .thenReturn(jpegResolution("smith-001.jpg"));
      when(downloadUrlService.presignObject(
              "Image/Original/2025/01/smith-001.jpg", "image/jpeg", "smith-001.jpg"))
          .thenReturn(PRESIGNED);

      mockMvc
          .perform(get("/api/read/content/images/10/download").param("format", "original"))
          .andExpect(status().isFound())
          .andExpect(header().string("Location", PRESIGNED.toString()));
    }

    @Test
    void refused_returns401_andResolvesNothing() throws Exception {
      when(downloadAccessService.canDownloadImage(eq(10L), any())).thenReturn(false);

      mockMvc
          .perform(get("/api/read/content/images/10/download"))
          .andExpect(status().isUnauthorized());

      verify(contentService, never()).resolveImageDownload(any(), any());
      verify(downloadUrlService, never()).presignObject(any(), any(), any());
    }

    @Test
    void serviceThrowsNotFound_returns404() throws Exception {
      when(downloadAccessService.canDownloadImage(eq(10L), any())).thenReturn(true);
      when(contentService.resolveImageDownload(10L, "original"))
          .thenThrow(new ResourceNotFoundException("No original available for image 10"));

      mockMvc
          .perform(get("/api/read/content/images/10/download").param("format", "original"))
          .andExpect(status().isNotFound());

      verify(downloadUrlService, never()).presignObject(any(), any(), any());
    }

    @Test
    void formatUnsupported_returns400() throws Exception {
      when(downloadAccessService.canDownloadImage(eq(10L), any())).thenReturn(true);
      when(contentService.resolveImageDownload(10L, "raw"))
          .thenThrow(new IllegalArgumentException("Unsupported download format: raw"));

      mockMvc
          .perform(get("/api/read/content/images/10/download").param("format", "raw"))
          .andExpect(status().isBadRequest());

      verify(downloadUrlService, never()).presignObject(any(), any(), any());
    }
  }

  @Nested
  class CollectionDownload {

    @Test
    void multipleImages_buildsZipAndRedirects() throws Exception {
      when(collectionService.findViewableEntityBySlug("smith-wedding")).thenReturn(gallery());
      when(downloadAccessService.canDownloadCollection(any(), any())).thenReturn(true);
      when(contentService.findImagesForCollection(1L)).thenReturn(images(1L, 2L));
      when(downloadAccessService.canDownloadImages(anyCollection(), any())).thenReturn(true);
      when(contentService.resolveCollectionDownloadEntries(any(), eq("web")))
          .thenReturn(List.of(webResolution("first.webp"), webResolution("second.webp")));
      when(contentService.collectionZipFilename("smith-wedding", 1L))
          .thenReturn("smith-wedding-1.zip");
      when(downloadUrlService.zipToS3AndPresign(any(), eq("smith-wedding-1.zip")))
          .thenReturn(ZIP_PRESIGNED);

      mockMvc
          .perform(get("/api/read/collections/smith-wedding/download"))
          .andExpect(status().isFound())
          .andExpect(header().string("Location", ZIP_PRESIGNED.toString()));
    }

    @Test
    @SuppressWarnings("unchecked")
    void wholeCollection_checksEveryMemberImage() throws Exception {
      when(collectionService.findViewableEntityBySlug("smith-wedding")).thenReturn(gallery());
      when(downloadAccessService.canDownloadCollection(any(), any())).thenReturn(true);
      when(contentService.findImagesForCollection(1L)).thenReturn(images(1L, 2L, 3L));
      when(downloadAccessService.canDownloadImages(anyCollection(), any())).thenReturn(false);

      mockMvc
          .perform(get("/api/read/collections/smith-wedding/download"))
          .andExpect(status().isUnauthorized());

      ArgumentCaptor<Collection<Long>> captor = ArgumentCaptor.forClass(Collection.class);
      verify(downloadAccessService).canDownloadImages(captor.capture(), any());
      assertThat(captor.getValue()).containsExactlyInAnyOrder(1L, 2L, 3L);
      verify(contentService, never()).resolveCollectionDownloadEntries(any(), any());
      verify(downloadUrlService, never()).zipToS3AndPresign(any(), any());
      verify(downloadUrlService, never()).presignObject(any(), any(), any());
    }

    @Test
    void singleImage_skipsZipAndRedirectsToImage() throws Exception {
      when(collectionService.findViewableEntityBySlug("smith-wedding")).thenReturn(gallery());
      when(downloadAccessService.canDownloadCollection(any(), any())).thenReturn(true);
      when(contentService.findImagesForCollection(1L)).thenReturn(images(1583L, 1584L));
      when(downloadAccessService.canDownloadImages(anyCollection(), any())).thenReturn(true);
      when(contentService.resolveCollectionDownloadEntries(any(), eq("original")))
          .thenReturn(List.of(jpegResolution("only.jpg")));
      when(downloadUrlService.presignObject(
              "Image/Original/2025/01/only.jpg", "image/jpeg", "only.jpg"))
          .thenReturn(PRESIGNED);

      mockMvc
          .perform(
              get("/api/read/collections/smith-wedding/download")
                  .param("format", "original")
                  .param("imageIds", "1583"))
          .andExpect(status().isFound())
          .andExpect(header().string("Location", PRESIGNED.toString()));

      verify(downloadUrlService, never()).zipToS3AndPresign(any(), any());
    }

    @Test
    void imageIdOutsideTheCollection_returns404_beforeThePerImageCheck() throws Exception {
      when(collectionService.findViewableEntityBySlug("smith-wedding")).thenReturn(gallery());
      when(downloadAccessService.canDownloadCollection(any(), any())).thenReturn(true);
      when(contentService.findImagesForCollection(1L)).thenReturn(images(1L, 2L));

      mockMvc
          .perform(get("/api/read/collections/smith-wedding/download").param("imageIds", "1", "99"))
          .andExpect(status().isNotFound());

      verify(downloadAccessService, never()).canDownloadImages(any(), any());
      verify(contentService, never()).resolveCollectionDownloadEntries(any(), any());
    }

    @Test
    void noRightOnTheCollection_returns401_beforeLoadingItsImages() throws Exception {
      when(collectionService.findViewableEntityBySlug("smith-wedding")).thenReturn(gallery());
      when(downloadAccessService.canDownloadCollection(any(), any())).thenReturn(false);

      mockMvc
          .perform(get("/api/read/collections/smith-wedding/download").param("imageIds", "1", "99"))
          .andExpect(status().isUnauthorized());

      verify(contentService, never()).findImagesForCollection(any());
      verify(downloadAccessService, never()).canDownloadImages(any(), any());
    }

    @Test
    void duplicateIds_selectionNameCountsFilesServed() throws Exception {
      when(collectionService.findViewableEntityBySlug("smith-wedding")).thenReturn(gallery());
      when(downloadAccessService.canDownloadCollection(any(), any())).thenReturn(true);
      when(contentService.findImagesForCollection(1L)).thenReturn(images(5L, 6L, 7L));
      when(downloadAccessService.canDownloadImages(anyCollection(), any())).thenReturn(true);
      when(contentService.resolveCollectionDownloadEntries(any(), eq("web")))
          .thenReturn(List.of(webResolution("five.webp"), webResolution("six.webp")));
      when(contentService.collectionZipFilename("smith-wedding", 1L))
          .thenReturn("smith-wedding-1.zip");
      when(downloadUrlService.zipToS3AndPresign(any(), any())).thenReturn(ZIP_PRESIGNED);

      mockMvc
          .perform(
              get("/api/read/collections/smith-wedding/download")
                  .param("imageIds", "5", "6", "6", "6"))
          .andExpect(status().isFound());

      verify(downloadUrlService).zipToS3AndPresign(any(), eq("smith-wedding-1-selection-2.zip"));
    }

    @Test
    void hiddenSlug_returns404() throws Exception {
      when(collectionService.findViewableEntityBySlug("secret"))
          .thenThrow(new ResourceNotFoundException("Collection not found with slug: secret"));

      mockMvc
          .perform(get("/api/read/collections/secret/download"))
          .andExpect(status().isNotFound());

      verify(downloadAccessService, never()).canDownloadImages(any(), any());
    }

    @Test
    void emptyCollection_returns404() throws Exception {
      when(collectionService.findViewableEntityBySlug("smith-wedding")).thenReturn(gallery());
      when(downloadAccessService.canDownloadCollection(any(), any())).thenReturn(true);
      when(contentService.findImagesForCollection(1L)).thenReturn(List.of());

      mockMvc
          .perform(get("/api/read/collections/smith-wedding/download"))
          .andExpect(status().isNotFound());

      verify(downloadUrlService, never()).zipToS3AndPresign(any(), any());
    }

    @Test
    void emptyResolution_returns404() throws Exception {
      when(collectionService.findViewableEntityBySlug("smith-wedding")).thenReturn(gallery());
      when(downloadAccessService.canDownloadCollection(any(), any())).thenReturn(true);
      when(contentService.findImagesForCollection(1L)).thenReturn(images(1L));
      when(downloadAccessService.canDownloadImages(anyCollection(), any())).thenReturn(true);
      when(contentService.resolveCollectionDownloadEntries(any(), eq("web"))).thenReturn(List.of());

      mockMvc
          .perform(get("/api/read/collections/smith-wedding/download"))
          .andExpect(status().isNotFound());

      verify(downloadUrlService, never()).zipToS3AndPresign(any(), any());
    }

    @Test
    @SuppressWarnings("unchecked")
    void imageIdsSubset_passesSelectedImagesToResolverAndUsesSelectionFilename() throws Exception {
      when(collectionService.findViewableEntityBySlug("smith-wedding")).thenReturn(gallery());
      when(downloadAccessService.canDownloadCollection(any(), any())).thenReturn(true);
      when(contentService.findImagesForCollection(1L)).thenReturn(images(1L, 2L, 3L));
      when(downloadAccessService.canDownloadImages(anyCollection(), any())).thenReturn(true);
      when(contentService.resolveCollectionDownloadEntries(any(), eq("web")))
          .thenReturn(List.of(webResolution("first.webp"), webResolution("third.webp")));
      when(contentService.collectionZipFilename("smith-wedding", 1L))
          .thenReturn("smith-wedding-1.zip");
      when(downloadUrlService.zipToS3AndPresign(any(), any())).thenReturn(ZIP_PRESIGNED);

      mockMvc
          .perform(
              get("/api/read/collections/smith-wedding/download")
                  .param("format", "web")
                  .param("imageIds", "1", "3"))
          .andExpect(status().isFound());

      verify(downloadUrlService).zipToS3AndPresign(any(), eq("smith-wedding-1-selection-2.zip"));

      ArgumentCaptor<Collection<Long>> checked = ArgumentCaptor.forClass(Collection.class);
      verify(downloadAccessService).canDownloadImages(checked.capture(), any());
      assertThat(checked.getValue()).containsExactlyInAnyOrder(1L, 3L);

      ArgumentCaptor<List<ContentImageEntity>> imagesCaptor = ArgumentCaptor.forClass(List.class);
      verify(contentService).resolveCollectionDownloadEntries(imagesCaptor.capture(), eq("web"));
      assertThat(imagesCaptor.getValue())
          .extracting(ContentImageEntity::getId)
          .containsExactly(1L, 3L);
    }
  }
}
