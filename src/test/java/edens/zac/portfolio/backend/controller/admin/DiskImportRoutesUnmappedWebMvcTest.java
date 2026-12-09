package edens.zac.portfolio.backend.controller.admin;

import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import edens.zac.portfolio.backend.config.FlybySessionFilter;
import edens.zac.portfolio.backend.config.InternalSecretFilter;
import edens.zac.portfolio.backend.config.SecurityConfig;
import edens.zac.portfolio.backend.config.SessionAuthenticationFilter;
import edens.zac.portfolio.backend.model.AuthPrincipal;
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
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.WebMvcTest;
import org.springframework.boot.test.mock.mockito.MockBean;
import org.springframework.context.annotation.ComponentScan;
import org.springframework.context.annotation.FilterType;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.test.context.TestPropertySource;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Outside the {@code dev} profile the disk-import routes do not exist, so an admin carrying a valid
 * session and the internal secret gets 404 and nothing reaches the import pipeline. The routes read
 * any path the server can read, which is only safe on the owner's machine. Each subclass runs this
 * under one profile set; {@code prod,dev} cannot boot at all, which {@code DevProdProfileGuardTest}
 * pins. {@link DiskImportRoutesDevWebMvcTest} pins that the routes still work under {@code dev}.
 */
@WebMvcTest(
    controllers = AdminController.class,
    includeFilters =
        @ComponentScan.Filter(
            type = FilterType.REGEX,
            pattern = "edens\\.zac\\.portfolio\\.backend\\.controller\\.admin\\.DiskImport.*"))
@TestPropertySource(properties = "internal.api.secret=test-secret")
@Import({
  SecurityConfig.class,
  SessionAuthenticationFilter.class,
  FlybySessionFilter.class,
  InternalSecretFilter.class
})
abstract class DiskImportRoutesUnmappedWebMvcTest {

  private static final String BODY = "{\"files\":[{\"jpegPath\":\"/etc/passwd\"}]}";

  @Autowired private MockMvc mockMvc;

  @MockBean private SessionService sessionService;
  @MockBean private ShareLinkService shareLinkService;
  @MockBean private AdminHomeService adminHomeService;
  @MockBean private CollectionService collectionService;
  @MockBean private ContentService contentService;
  @MockBean private ImageUploadPipelineService imageUploadPipelineService;
  @MockBean private JobTrackingService jobTrackingService;
  @MockBean private MetadataService metadataService;

  @BeforeEach
  void adminSession() {
    when(sessionService.resolve(eq("admin-token")))
        .thenReturn(Optional.of(new AuthPrincipal(1L, "admin@example.com", true, false)));
  }

  @ParameterizedTest
  @ValueSource(
      strings = {"/api/admin/content/images/5/from-disk", "/api/admin/content/images/ingest"})
  void diskImportRouteIsNotFoundForAdmin(String path) throws Exception {
    mockMvc
        .perform(
            post(path)
                .header("X-Internal-Secret", "test-secret")
                .cookie(new Cookie("ezac_session", "admin-token"))
                .contentType(MediaType.APPLICATION_JSON)
                .content(BODY))
        .andExpect(status().isNotFound());

    verifyNoInteractions(imageUploadPipelineService);
  }
}
