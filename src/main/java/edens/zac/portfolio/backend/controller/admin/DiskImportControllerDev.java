package edens.zac.portfolio.backend.controller.admin;

import edens.zac.portfolio.backend.model.DiskUploadRequest;
import edens.zac.portfolio.backend.services.ImageUploadPipelineService;
import jakarta.validation.Valid;
import java.util.Map;
import lombok.RequiredArgsConstructor;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * Disk-import routes used by the Lightroom export plugin on the owner's machine. They read image
 * files from paths named in the request body, so they exist only under the {@code dev} profile; in
 * prod they are not mapped and return 404. Poll a started job with {@code GET
 * /api/admin/content/images/jobs/{jobId}} on {@link AdminController}.
 */
@Profile("dev")
@RequiredArgsConstructor
@RestController
@RequestMapping("/api/admin/content/images")
class DiskImportControllerDev {

  private final ImageUploadPipelineService imageUploadPipelineService;

  /** Import files from disk into an existing collection. Returns 202 with a job id. */
  @PostMapping("/{collectionId}/from-disk")
  public ResponseEntity<Map<String, Object>> createImagesFromDisk(
      @PathVariable Long collectionId, @RequestBody @Valid DiskUploadRequest request) {
    var jobStatus = imageUploadPipelineService.processFilesFromDisk(collectionId, request);
    return accepted(jobStatus.jobId().toString(), jobStatus.totalFiles());
  }

  /**
   * Import files from disk into one date-based collection per capture day. Returns 202 with a job
   * id.
   */
  @PostMapping("/ingest")
  public ResponseEntity<Map<String, Object>> ingestImages(
      @RequestBody @Valid DiskUploadRequest request) {
    var jobStatus = imageUploadPipelineService.ingestFilesGroupedByDay(request);
    return accepted(jobStatus.jobId().toString(), jobStatus.totalFiles());
  }

  private static ResponseEntity<Map<String, Object>> accepted(String jobId, int totalFiles) {
    return ResponseEntity.status(HttpStatus.ACCEPTED)
        .body(Map.of("jobId", jobId, "totalFiles", totalFiles, "message", "Processing started"));
  }
}
