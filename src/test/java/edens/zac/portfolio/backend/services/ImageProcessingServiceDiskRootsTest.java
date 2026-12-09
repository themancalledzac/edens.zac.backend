package edens.zac.portfolio.backend.services;

import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;

import edens.zac.portfolio.backend.config.DiskImportRoots;
import edens.zac.portfolio.backend.dao.ContentRepository;
import edens.zac.portfolio.backend.dao.EquipmentRepository;
import edens.zac.portfolio.backend.dao.LocationRepository;
import edens.zac.portfolio.backend.services.validator.ContentValidator;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import software.amazon.awssdk.core.sync.RequestBody;
import software.amazon.awssdk.services.s3.S3Client;
import software.amazon.awssdk.services.s3.model.PutObjectRequest;

/**
 * Both places a disk-import request string becomes a file path refuse a path outside the configured
 * roots before anything is read or sent to S3.
 */
@ExtendWith(MockitoExtension.class)
class ImageProcessingServiceDiskRootsTest {

  @Mock private S3Client s3Client;
  @Mock private ReadCacheInvalidator readCacheInvalidator;
  @Mock private ContentRepository contentRepository;
  @Mock private EquipmentRepository equipmentRepository;
  @Mock private LocationRepository locationRepository;
  @Mock private ImageMetadataExtractor imageMetadataExtractor;
  @Mock private ContentValidator contentValidator;

  @TempDir Path temp;

  private ImageProcessingService service;
  private Path insideRaw;
  private Path insideJpeg;
  private Path outside;

  @BeforeEach
  void setUp() throws IOException {
    Path root = Files.createDirectories(temp.resolve("Photography"));
    insideRaw = Files.writeString(root.resolve("a.NEF"), "raw");
    insideJpeg = Files.writeString(root.resolve("a.jpg"), "jpg");
    outside = Files.writeString(temp.resolve("secret.txt"), "s");
    service =
        new ImageProcessingService(
            s3Client,
            readCacheInvalidator,
            contentRepository,
            equipmentRepository,
            locationRepository,
            imageMetadataExtractor,
            contentValidator,
            new DiskImportRoots(root.toString()),
            "test-bucket",
            "test.cloudfront.net");
  }

  @Test
  void prepareImageFromDiskRefusesAJpegOutsideTheRoots() {
    assertThatThrownBy(() -> service.prepareImageFromDisk(outside.toString(), null))
        .isInstanceOf(IllegalArgumentException.class);

    verifyNoInteractions(s3Client, imageMetadataExtractor);
  }

  @Test
  void prepareImageFromDiskRefusesARawOutsideTheRoots() {
    assertThatThrownBy(
            () -> service.prepareImageFromDisk(insideJpeg.toString(), outside.toString()))
        .isInstanceOf(IllegalArgumentException.class);

    verifyNoInteractions(s3Client, imageMetadataExtractor);
  }

  @Test
  void uploadRawRefusesAPathOutsideTheRoots() {
    service.uploadRawAndUpdateDb(7L, outside.toString(), 2026, 1);

    verifyNoInteractions(s3Client, contentRepository);
  }

  @Test
  void uploadRawStreamsAFileInsideTheRoots() {
    service.uploadRawAndUpdateDb(7L, insideRaw.toString(), 2026, 1);

    verify(s3Client).putObject(any(PutObjectRequest.class), any(RequestBody.class));
    verify(contentRepository).updateImageRawUrl(eq(7L), any());
  }
}
