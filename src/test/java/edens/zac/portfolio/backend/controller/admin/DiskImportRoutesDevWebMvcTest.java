package edens.zac.portfolio.backend.controller.admin;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import edens.zac.portfolio.backend.config.FlybySessionFilter;
import edens.zac.portfolio.backend.config.SecurityConfig;
import edens.zac.portfolio.backend.config.SessionAuthenticationFilter;
import edens.zac.portfolio.backend.dao.AppUserRepository;
import edens.zac.portfolio.backend.model.AuthPrincipal;
import edens.zac.portfolio.backend.model.DiskUploadRequest;
import edens.zac.portfolio.backend.services.AdminHomeService;
import edens.zac.portfolio.backend.services.CollectionService;
import edens.zac.portfolio.backend.services.ContentService;
import edens.zac.portfolio.backend.services.ImageUploadPipelineService;
import edens.zac.portfolio.backend.services.JobTrackingService;
import edens.zac.portfolio.backend.services.MetadataService;
import edens.zac.portfolio.backend.services.SessionService;
import edens.zac.portfolio.backend.services.ShareLinkService;
import jakarta.servlet.http.Cookie;
import java.util.Optional;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Under the {@code dev} profile an admin still reaches both disk-import routes, which is how the
 * Lightroom export plugin ingests photos from the owner's machine. Companion to {@link
 * DiskImportRoutesProdWebMvcTest}.
 */
@WebMvcTest(
    controllers = AdminController.class,
    includeFilters =
        @ComponentScan.Filter(
            type = FilterType.REGEX,
            pattern = "edens\\.zac\\.portfolio\\.backend\\.controller\\.admin\\.DiskImport.*"))
@ActiveProfiles("dev")
@Import({SecurityConfig.class, SessionAuthenticationFilter.class, FlybySessionFilter.class})
class DiskImportRoutesDevWebMvcTest {

  private static final String BODY = "{\"files\":[{\"jpegPath\":\"/tmp/photo.jpg\"}]}";

  @Autowired private MockMvc mockMvc;

  @MockBean private SessionService sessionService;
  @MockBean private ShareLinkService shareLinkService;
  @MockBean private AdminHomeService adminHomeService;
  @MockBean private CollectionService collectionService;
  @MockBean private ContentService contentService;
  @MockBean private ImageUploadPipelineService imageUploadPipelineService;
  @MockBean private JobTrackingService jobTrackingService;
  @MockBean private MetadataService metadataService;
  @MockBean private AppUserRepository appUserRepository;

  private JobTrackingService.JobStatus jobStatus;

  @BeforeEach
  void adminSessionAndJob() {
    when(sessionService.resolve(eq("admin-token")))
        .thenReturn(Optional.of(new AuthPrincipal(1L, "admin@example.com", true, false)));
    jobStatus = mock(JobTrackingService.JobStatus.class);
    when(jobStatus.jobId()).thenReturn(UUID.randomUUID());
    when(jobStatus.totalFiles()).thenReturn(1);
  }

  @Test
  void fromDiskReachesThePipeline() throws Exception {
    when(imageUploadPipelineService.processFilesFromDisk(eq(5L), any(DiskUploadRequest.class)))
        .thenReturn(jobStatus);

    mockMvc
        .perform(
            post("/api/admin/content/images/5/from-disk")
                .cookie(new Cookie("ezac_session", "admin-token"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(BODY))
        .andExpect(status().isAccepted());

    verify(imageUploadPipelineService).processFilesFromDisk(eq(5L), any(DiskUploadRequest.class));
  }

  @Test
  void ingestReachesThePipeline() throws Exception {
    when(imageUploadPipelineService.ingestFilesGroupedByDay(any(DiskUploadRequest.class)))
        .thenReturn(jobStatus);

    mockMvc
        .perform(
            post("/api/admin/content/images/ingest")
                .cookie(new Cookie("ezac_session", "admin-token"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(BODY))
        .andExpect(status().isAccepted());

    verify(imageUploadPipelineService).ingestFilesGroupedByDay(any(DiskUploadRequest.class));
  }
}
