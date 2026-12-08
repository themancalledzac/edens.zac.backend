package edens.zac.portfolio.backend.controller.admin;

import static org.hamcrest.Matchers.is;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import edens.zac.portfolio.backend.config.GlobalExceptionHandler;
import edens.zac.portfolio.backend.model.DiskUploadRequest;
import edens.zac.portfolio.backend.services.ImageUploadPipelineService;
import edens.zac.portfolio.backend.services.JobTrackingService;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

@ExtendWith(MockitoExtension.class)
class DiskImportControllerDevTest {

  @Mock private ImageUploadPipelineService imageUploadPipelineService;

  @InjectMocks private DiskImportControllerDev diskImportController;

  private MockMvc mockMvc;

  private final ObjectMapper objectMapper = new ObjectMapper();

  @BeforeEach
  void setUp() {
    mockMvc =
        MockMvcBuilders.standaloneSetup(diskImportController)
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();
  }

  private static JobTrackingService.JobStatus jobStatus(UUID jobId, int totalFiles) {
    JobTrackingService.JobStatus jobStatus = mock(JobTrackingService.JobStatus.class);
    when(jobStatus.jobId()).thenReturn(jobId);
    when(jobStatus.totalFiles()).thenReturn(totalFiles);
    return jobStatus;
  }

  @Test
  @DisplayName("POST /content/images/{collectionId}/from-disk should accept and return job ID")
  void createImagesFromDisk_shouldAcceptAndReturnJobId() throws Exception {
    UUID jobId = UUID.randomUUID();
    var job = jobStatus(jobId, 3);
    when(imageUploadPipelineService.processFilesFromDisk(eq(5L), any(DiskUploadRequest.class)))
        .thenReturn(job);

    DiskUploadRequest request =
        new DiskUploadRequest(
            List.of(
                new DiskUploadRequest.FileEntry("/tmp/photo1.jpg", null, null, null, null, null),
                new DiskUploadRequest.FileEntry("/tmp/photo2.jpg", null, null, null, null, null),
                new DiskUploadRequest.FileEntry(
                    "/tmp/photo3.jpg", "/tmp/photo3.nef", null, null, null, null)),
            null);

    mockMvc
        .perform(
            post("/api/admin/content/images/{collectionId}/from-disk", 5L)
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
        .andExpect(status().isAccepted())
        .andExpect(jsonPath("$.jobId", is(jobId.toString())))
        .andExpect(jsonPath("$.totalFiles", is(3)))
        .andExpect(jsonPath("$.message", is("Processing started")));

    verify(imageUploadPipelineService).processFilesFromDisk(eq(5L), any(DiskUploadRequest.class));
  }

  @Test
  @DisplayName("POST /content/images/ingest should accept and return job ID (no collectionId)")
  void ingestImages_shouldAcceptAndReturnJobId() throws Exception {
    UUID jobId = UUID.randomUUID();
    var job = jobStatus(jobId, 2);
    when(imageUploadPipelineService.ingestFilesGroupedByDay(any(DiskUploadRequest.class)))
        .thenReturn(job);

    DiskUploadRequest request =
        new DiskUploadRequest(
            List.of(
                new DiskUploadRequest.FileEntry(
                    "/tmp/photo1.jpg",
                    null,
                    List.of("Alice"),
                    List.of("street", "film"),
                    List.of("Amsterdam"),
                    "2024-03-24"),
                new DiskUploadRequest.FileEntry(
                    "/tmp/photo2.jpg", null, null, null, null, "2024-03-25")),
            null);

    mockMvc
        .perform(
            post("/api/admin/content/images/ingest")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
        .andExpect(status().isAccepted())
        .andExpect(jsonPath("$.jobId", is(jobId.toString())))
        .andExpect(jsonPath("$.totalFiles", is(2)))
        .andExpect(jsonPath("$.message", is("Processing started")));

    verify(imageUploadPipelineService).ingestFilesGroupedByDay(any(DiskUploadRequest.class));
  }

  @Test
  @DisplayName("POST /content/images/ingest should reject empty files list with 400")
  void ingestImages_emptyFiles_shouldReturnBadRequest() throws Exception {
    DiskUploadRequest request = new DiskUploadRequest(List.of(), null);

    mockMvc
        .perform(
            post("/api/admin/content/images/ingest")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
        .andExpect(status().isBadRequest());

    verify(imageUploadPipelineService, never()).ingestFilesGroupedByDay(any());
  }
}
