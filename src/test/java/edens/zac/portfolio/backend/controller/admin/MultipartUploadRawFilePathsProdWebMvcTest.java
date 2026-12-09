package edens.zac.portfolio.backend.controller.admin;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.multipart;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import edens.zac.portfolio.backend.config.FlybySessionFilter;
import edens.zac.portfolio.backend.config.InternalSecretFilter;
import edens.zac.portfolio.backend.config.SecurityConfig;
import edens.zac.portfolio.backend.config.SessionAuthenticationFilter;
import edens.zac.portfolio.backend.model.AuthPrincipal;
import edens.zac.portfolio.backend.model.CollectionRequests;
import edens.zac.portfolio.backend.model.ImageUploadResult;
import edens.zac.portfolio.backend.services.AdminHomeService;
import edens.zac.portfolio.backend.services.CollectionService;
import edens.zac.portfolio.backend.services.ContentService;
import edens.zac.portfolio.backend.services.ImageUploadPipelineService;
import edens.zac.portfolio.backend.services.JobTrackingService;
import edens.zac.portfolio.backend.services.MetadataService;
import edens.zac.portfolio.backend.services.SessionService;
import edens.zac.portfolio.backend.services.ShareLinkService;
import jakarta.servlet.http.Cookie;
import java.util.List;
import java.util.Optional;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Under {@code prod}, the two multipart upload routes ignore a {@code rawFilePaths} field. The
 * upload still succeeds, and no server path reaches the pipeline, so nothing can read a file named
 * in the request.
 */
@WebMvcTest(controllers = AdminController.class)
@ActiveProfiles("prod")
@TestPropertySource(properties = "internal.api.secret=test-secret")
@Import({
  SecurityConfig.class,
  SessionAuthenticationFilter.class,
  FlybySessionFilter.class,
  InternalSecretFilter.class
})
class MultipartUploadRawFilePathsProdWebMvcTest {

  private static final String RAW_FILE_PATHS = "x.jpg|/etc/passwd";

  @Autowired private MockMvc mockMvc;

  @MockBean private SessionService sessionService;
  @MockBean private ShareLinkService shareLinkService;
  @MockBean private AdminHomeService adminHomeService;
  @MockBean private CollectionService collectionService;
  @MockBean private ContentService contentService;
  @MockBean private ImageUploadPipelineService imageUploadPipelineService;
  @MockBean private JobTrackingService jobTrackingService;
  @MockBean private MetadataService metadataService;

  private final MockMultipartFile file =
      new MockMultipartFile("files", "x.jpg", "image/jpeg", new byte[] {1, 2, 3});

  @BeforeEach
  void adminSession() {
    when(sessionService.resolve(eq("admin-token")))
        .thenReturn(Optional.of(new AuthPrincipal(1L, "admin@example.com", true, false)));
  }

  @Test
  void uploadToCollectionIgnoresRawFilePaths() throws Exception {
    when(imageUploadPipelineService.createImagesParallel(eq(5L), anyList()))
        .thenReturn(new ImageUploadResult(5L, List.of(), List.of(), List.of()));

    mockMvc
        .perform(
            multipart("/api/admin/content/images/5")
                .file(file)
                .param("rawFilePaths", RAW_FILE_PATHS)
                .header("X-Internal-Secret", "test-secret")
                .cookie(new Cookie("ezac_session", "admin-token")))
        .andExpect(status().isCreated());

    verify(imageUploadPipelineService).createImagesParallel(eq(5L), anyList());
    verifyNoMoreInteractions(imageUploadPipelineService);
  }

  @Test
  void createCollectionUploadIgnoresRawFilePaths() throws Exception {
    when(imageUploadPipelineService.createCollectionWithImages(any(), anyList()))
        .thenReturn(new ImageUploadResult(9L, List.of(), List.of(), List.of()));

    mockMvc
        .perform(
            multipart("/api/admin/content/images/create-collection")
                .file(file)
                .param("title", "Trip")
                .param("rawFilePaths", RAW_FILE_PATHS)
                .header("X-Internal-Secret", "test-secret")
                .cookie(new Cookie("ezac_session", "admin-token")))
        .andExpect(status().isCreated());

    verify(imageUploadPipelineService)
        .createCollectionWithImages(any(CollectionRequests.Create.class), anyList());
    verifyNoMoreInteractions(imageUploadPipelineService);
  }
}
