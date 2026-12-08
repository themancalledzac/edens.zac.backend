package edens.zac.portfolio.backend.controller.admin;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyList;
import static org.mockito.ArgumentMatchers.anyMap;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.*;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import edens.zac.portfolio.backend.config.GlobalExceptionHandler;
import edens.zac.portfolio.backend.config.ResourceNotFoundException;
import edens.zac.portfolio.backend.model.*;
import edens.zac.portfolio.backend.services.ContentService;
import edens.zac.portfolio.backend.services.ImageUploadPipelineService;
import edens.zac.portfolio.backend.services.JobTrackingService;
import edens.zac.portfolio.backend.services.MetadataService;
import edens.zac.portfolio.backend.types.ContentType;
import java.time.LocalDate;
import java.util.*;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockMultipartFile;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

@ExtendWith(MockitoExtension.class)
class AdminControllerTest {

  private MockMvc mockMvc;

  @Mock private ContentService contentService;

  @Mock private ImageUploadPipelineService imageUploadPipelineService;

  @Mock private JobTrackingService jobTrackingService;

  @Mock private MetadataService metadataService;

  @InjectMocks private AdminController adminController;

  private ObjectMapper objectMapper;

  private List<ContentModels.Image> testImages;

  @BeforeEach
  void setUp() {
    objectMapper = new ObjectMapper();
    objectMapper.findAndRegisterModules();

    mockMvc =
        MockMvcBuilders.standaloneSetup(adminController)
            .setControllerAdvice(new GlobalExceptionHandler())
            .build();

    ContentModels.Image testImage =
        new ContentModels.Image(
            1L,
            ContentType.IMAGE,
            "Test Image",
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            null,
            List.of());

    testImages = List.of(testImage);
  }

  @Test
  @DisplayName("PATCH /content/images should update images with tags")
  void updateImages_shouldUpdateImagesWithTags() throws Exception {
    CollectionRequests.TagUpdate tagUpdate =
        new CollectionRequests.TagUpdate(
            List.of(1L, 2L), List.of("landscape", "nature"), List.of(3L));

    ContentImageUpdateRequest updateRequest =
        ContentImageUpdateRequest.builder()
            .id(1L)
            .title("Updated Image with Tags")
            .tags(tagUpdate)
            .build();

    Map<String, Object> response = new HashMap<>();
    response.put("updatedImages", testImages);
    response.put("newTags", new ArrayList<>());
    response.put("newPeople", new ArrayList<>());

    when(contentService.updateImages(any(List.class))).thenReturn(response);

    mockMvc
        .perform(
            patch("/api/admin/content/images")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(List.of(updateRequest))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.updatedImages", notNullValue()))
        .andExpect(jsonPath("$.updatedImages", hasSize(1)))
        .andExpect(jsonPath("$.updatedImages[0].id", is(1)));

    verify(contentService).updateImages(any(List.class));
  }

  @Test
  @DisplayName("PATCH /content/images rejects an element missing its required id")
  void updateImages_elementMissingId_is400() throws Exception {
    String body = "[{\"title\":\"no id\"}]";

    mockMvc
        .perform(
            patch("/api/admin/content/images")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        .andExpect(status().isBadRequest());

    verify(contentService, never()).updateImages(any(List.class));
  }

  @Test
  @DisplayName("PATCH /content/images rejects a rating outside the 0-5 the column allows")
  void updateImages_ratingOutOfRange_is400() throws Exception {
    String body = "[{\"id\":1,\"rating\":9}]";

    mockMvc
        .perform(
            patch("/api/admin/content/images")
                .contentType(MediaType.APPLICATION_JSON)
                .content(body))
        .andExpect(status().isBadRequest());

    verify(contentService, never()).updateImages(any(List.class));
  }

  @Test
  @DisplayName("PATCH /content/images should update images with people")
  void updateImages_shouldUpdateImagesWithPeople() throws Exception {
    CollectionRequests.PersonUpdate personUpdate =
        new CollectionRequests.PersonUpdate(
            List.of(5L, 6L), List.of("John Doe", "Jane Smith"), List.of(7L));

    ContentImageUpdateRequest updateRequest =
        ContentImageUpdateRequest.builder()
            .id(1L)
            .title("Updated Image with People")
            .people(personUpdate)
            .build();

    Map<String, Object> response = new HashMap<>();
    response.put("updatedImages", testImages);
    response.put("newTags", new ArrayList<>());
    response.put("newPeople", new ArrayList<>());

    when(contentService.updateImages(any(List.class))).thenReturn(response);

    mockMvc
        .perform(
            patch("/api/admin/content/images")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(List.of(updateRequest))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.updatedImages", notNullValue()))
        .andExpect(jsonPath("$.updatedImages", hasSize(1)))
        .andExpect(jsonPath("$.updatedImages[0].id", is(1)));

    verify(contentService).updateImages(anyList());
  }

  @Test
  @DisplayName("PATCH /content/images should update images with camera/lens/filmType metadata")
  void updateImages_shouldUpdateImagesWithCameraLensFilmType() throws Exception {
    ContentImageUpdateRequest.CameraUpdate cameraUpdate =
        ContentImageUpdateRequest.CameraUpdate.builder().newValue("Canon AE-1").build();

    ContentImageUpdateRequest.LensUpdate lensUpdate =
        ContentImageUpdateRequest.LensUpdate.builder().newValue("50mm f/1.8").build();

    ContentImageUpdateRequest.FilmTypeUpdate filmTypeUpdate =
        ContentImageUpdateRequest.FilmTypeUpdate.builder().prev(1L).build();

    ContentImageUpdateRequest updateRequest =
        ContentImageUpdateRequest.builder()
            .id(1L)
            .title("Updated Image with Metadata")
            .camera(cameraUpdate)
            .lens(lensUpdate)
            .filmType(filmTypeUpdate)
            .iso(200)
            .build();

    Map<String, Object> response = new HashMap<>();
    response.put("updatedImages", testImages);
    response.put("newTags", new ArrayList<>());
    response.put("newPeople", new ArrayList<>());

    when(contentService.updateImages(any(List.class))).thenReturn(response);

    mockMvc
        .perform(
            patch("/api/admin/content/images")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(List.of(updateRequest))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.updatedImages", notNullValue()))
        .andExpect(jsonPath("$.updatedImages", hasSize(1)))
        .andExpect(jsonPath("$.updatedImages[0].id", is(1)));

    verify(contentService).updateImages(any(List.class));
  }

  @Test
  @DisplayName("PATCH /content/images should update images with all metadata combined")
  void updateImages_shouldUpdateImagesWithAllMetadata() throws Exception {
    CollectionRequests.TagUpdate tagUpdate =
        new CollectionRequests.TagUpdate(List.of(1L), List.of("travel"), List.of());

    CollectionRequests.PersonUpdate personUpdate =
        new CollectionRequests.PersonUpdate(List.of(5L), List.of("Alice"), List.of());

    ContentImageUpdateRequest.CameraUpdate cameraUpdate =
        ContentImageUpdateRequest.CameraUpdate.builder().newValue("Nikon F3").build();

    ContentImageUpdateRequest.LensUpdate lensUpdate =
        ContentImageUpdateRequest.LensUpdate.builder().newValue("85mm f/1.4").build();

    ContentImageUpdateRequest.FilmTypeUpdate filmTypeUpdate =
        ContentImageUpdateRequest.FilmTypeUpdate.builder().prev(2L).build();

    ContentImageUpdateRequest updateRequest =
        ContentImageUpdateRequest.builder()
            .id(1L)
            .title("Updated Image with All Metadata")
            .tags(tagUpdate)
            .people(personUpdate)
            .camera(cameraUpdate)
            .lens(lensUpdate)
            .filmType(filmTypeUpdate)
            .iso(400)
            .build();

    Map<String, Object> response = new HashMap<>();
    response.put("updatedImages", testImages);
    response.put("newTags", new ArrayList<>());
    response.put("newPeople", new ArrayList<>());

    when(contentService.updateImages(any(List.class))).thenReturn(response);

    mockMvc
        .perform(
            patch("/api/admin/content/images")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(List.of(updateRequest))))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.updatedImages", notNullValue()))
        .andExpect(jsonPath("$.updatedImages", hasSize(1)))
        .andExpect(jsonPath("$.updatedImages[0].id", is(1)));

    verify(contentService).updateImages(any(List.class));
  }

  @Test
  @DisplayName("PATCH /content/images should handle invalid request")
  void updateImages_shouldHandleInvalidRequest() throws Exception {
    ContentImageUpdateRequest updateRequest =
        ContentImageUpdateRequest.builder().id(999L).title("Non-existent Image").build();

    when(contentService.updateImages(any(List.class)))
        .thenThrow(new ResourceNotFoundException("Image not found with ID: 999"));

    mockMvc
        .perform(
            patch("/api/admin/content/images")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(List.of(updateRequest))))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.message", containsString("Image not found")));

    verify(contentService).updateImages(any(List.class));
  }

  @Test
  @DisplayName("PATCH /content/images should handle general errors")
  void updateImages_shouldHandleGeneralErrors() throws Exception {
    ContentImageUpdateRequest updateRequest =
        ContentImageUpdateRequest.builder().id(1L).title("Test Image").build();

    when(contentService.updateImages(any(List.class)))
        .thenThrow(new RuntimeException("Database error"));

    mockMvc
        .perform(
            patch("/api/admin/content/images")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(List.of(updateRequest))))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.message").value("An unexpected error occurred"));

    verify(contentService).updateImages(anyList());
  }

  @Test
  @DisplayName("POST /content/images/{collectionId} should create images in collection")
  void createImages_shouldCreateImagesInCollection() throws Exception {
    MockMultipartFile file1 =
        new MockMultipartFile("files", "photo1.jpg", MediaType.IMAGE_JPEG_VALUE, "img1".getBytes());
    MockMultipartFile file2 =
        new MockMultipartFile("files", "photo2.jpg", MediaType.IMAGE_JPEG_VALUE, "img2".getBytes());

    ImageUploadResult uploadResult = new ImageUploadResult(testImages, List.of(), List.of());

    when(imageUploadPipelineService.createImagesParallel(eq(1L), anyList(), anyMap()))
        .thenReturn(uploadResult);

    mockMvc
        .perform(multipart("/api/admin/content/images/{collectionId}", 1L).file(file1).file(file2))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.successful", hasSize(1)))
        .andExpect(jsonPath("$.successful[0].id", is(1)))
        .andExpect(jsonPath("$.failed", hasSize(0)));

    verify(imageUploadPipelineService).createImagesParallel(eq(1L), anyList(), anyMap());
    verify(contentService, never()).setCollectionLocationsIfMissing(any(), any());
  }

  @Test
  @DisplayName("POST /content/images/create-collection should create collection and upload images")
  void createCollectionWithImages_shouldCreateCollectionAndUploadImages() throws Exception {
    MockMultipartFile file =
        new MockMultipartFile("files", "photo.jpg", MediaType.IMAGE_JPEG_VALUE, "img".getBytes());

    ImageUploadResult uploadResult = new ImageUploadResult(42L, testImages, List.of(), List.of());

    when(imageUploadPipelineService.createCollectionWithImages(
            any(CollectionRequests.Create.class), anyList(), anyMap()))
        .thenReturn(uploadResult);

    mockMvc
        .perform(
            multipart("/api/admin/content/images/create-collection")
                .file(file)
                .param("title", "Test Collection")
                .param("type", "BLOG"))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.collectionId", is(42)))
        .andExpect(jsonPath("$.successful", hasSize(1)))
        .andExpect(jsonPath("$.successful[0].id", is(1)));

    verify(imageUploadPipelineService)
        .createCollectionWithImages(any(CollectionRequests.Create.class), anyList(), anyMap());
  }

  @Test
  @DisplayName("POST /content/images/create-collection should accept the isClient/isBlog booleans")
  void createCollectionWithImages_acceptsClientBlogBooleans() throws Exception {
    MockMultipartFile file =
        new MockMultipartFile("files", "photo.jpg", MediaType.IMAGE_JPEG_VALUE, "img".getBytes());

    ImageUploadResult uploadResult = new ImageUploadResult(43L, testImages, List.of(), List.of());

    when(imageUploadPipelineService.createCollectionWithImages(
            any(CollectionRequests.Create.class), anyList(), anyMap()))
        .thenReturn(uploadResult);

    mockMvc
        .perform(
            multipart("/api/admin/content/images/create-collection")
                .file(file)
                .param("title", "Smith Wedding")
                .param("isClient", "true")
                .param("isBlog", "false"))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.collectionId", is(43)));

    ArgumentCaptor<CollectionRequests.Create> createCaptor =
        ArgumentCaptor.forClass(CollectionRequests.Create.class);
    verify(imageUploadPipelineService)
        .createCollectionWithImages(createCaptor.capture(), anyList(), anyMap());
    assertThat(createCaptor.getValue().isClient()).isTrue();
    assertThat(createCaptor.getValue().isBlog()).isFalse();
  }

  @Test
  @DisplayName("POST /content/images/create-collection with no booleans binds both of them null")
  void createCollectionWithImages_noBooleans_bindsBothNull() throws Exception {
    MockMultipartFile file =
        new MockMultipartFile("files", "photo.jpg", MediaType.IMAGE_JPEG_VALUE, "img".getBytes());

    ImageUploadResult uploadResult = new ImageUploadResult(44L, testImages, List.of(), List.of());

    when(imageUploadPipelineService.createCollectionWithImages(
            any(CollectionRequests.Create.class), anyList(), anyMap()))
        .thenReturn(uploadResult);

    mockMvc
        .perform(
            multipart("/api/admin/content/images/create-collection")
                .file(file)
                .param("title", "Untyped Upload"))
        .andExpect(status().isCreated());

    ArgumentCaptor<CollectionRequests.Create> createCaptor =
        ArgumentCaptor.forClass(CollectionRequests.Create.class);
    verify(imageUploadPipelineService)
        .createCollectionWithImages(createCaptor.capture(), anyList(), anyMap());
    assertThat(createCaptor.getValue().isClient()).isNull();
    assertThat(createCaptor.getValue().isBlog()).isNull();
  }

  @Test
  @DisplayName("GET /content/images/jobs/{jobId} should return job status")
  void getJobStatus_shouldReturnJobStatus() throws Exception {
    UUID jobId = UUID.randomUUID();
    JobTrackingService.JobStatusResponse response =
        new JobTrackingService.JobStatusResponse(jobId, "PROCESSING", 5, 3, 2, 1, 0, List.of());

    when(jobTrackingService.getJob(jobId)).thenReturn(Optional.of(response));

    mockMvc
        .perform(get("/api/admin/content/images/jobs/{jobId}", jobId))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.jobId", is(jobId.toString())))
        .andExpect(jsonPath("$.status", is("PROCESSING")))
        .andExpect(jsonPath("$.totalFiles", is(5)))
        .andExpect(jsonPath("$.processed", is(3)));

    verify(jobTrackingService).getJob(jobId);
  }

  @Test
  @DisplayName("GET /content/images/jobs/{jobId} should return 404 when not found")
  void getJobStatus_shouldReturn404WhenNotFound() throws Exception {
    UUID jobId = UUID.randomUUID();
    when(jobTrackingService.getJob(jobId)).thenReturn(Optional.empty());

    mockMvc
        .perform(get("/api/admin/content/images/jobs/{jobId}", jobId))
        .andExpect(status().isNotFound());

    verify(jobTrackingService).getJob(jobId);
  }

  @Test
  @DisplayName("POST /content/tags should create a new tag")
  void createTag_shouldCreateNewTag() throws Exception {
    ContentRequests.CreateTag request = new ContentRequests.CreateTag("landscape");

    Map<String, Object> response = new HashMap<>();
    response.put("tag", new Records.Tag(1L, "landscape", "landscape"));
    response.put("message", "Tag created successfully");

    when(metadataService.createTag("landscape")).thenReturn(response);

    mockMvc
        .perform(
            post("/api/admin/content/tags")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.tag", notNullValue()))
        .andExpect(jsonPath("$.message", is("Tag created successfully")));

    verify(metadataService).createTag("landscape");
  }

  @Test
  @DisplayName("POST /content/tags should handle duplicate tag error")
  void createTag_shouldHandleDuplicateTagError() throws Exception {
    ContentRequests.CreateTag request = new ContentRequests.CreateTag("landscape");

    when(metadataService.createTag("landscape"))
        .thenThrow(new IllegalArgumentException("Tag already exists: landscape"));

    mockMvc
        .perform(
            post("/api/admin/content/tags")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message", containsString("Tag already exists")));

    verify(metadataService).createTag("landscape");
  }

  @Test
  @DisplayName("POST /content/tags should handle general errors")
  void createTag_shouldHandleGeneralErrors() throws Exception {
    ContentRequests.CreateTag request = new ContentRequests.CreateTag("landscape");

    when(metadataService.createTag("landscape")).thenThrow(new RuntimeException("Database error"));

    mockMvc
        .perform(
            post("/api/admin/content/tags")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.message").value("An unexpected error occurred"));

    verify(metadataService).createTag("landscape");
  }

  @Test
  @DisplayName("POST /content/people should create a new person")
  void createPerson_shouldCreateNewPerson() throws Exception {
    ContentRequests.CreatePerson request = new ContentRequests.CreatePerson("John Doe");

    Map<String, Object> response = new HashMap<>();
    response.put("person", new Records.Person(1L, "John Doe"));
    response.put("message", "Person created successfully");

    when(metadataService.createPerson("John Doe")).thenReturn(response);

    mockMvc
        .perform(
            post("/api/admin/content/people")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.person", notNullValue()))
        .andExpect(jsonPath("$.message", is("Person created successfully")));

    verify(metadataService).createPerson("John Doe");
  }

  @Test
  @DisplayName("POST /content/people should handle duplicate person error")
  void createPerson_shouldHandleDuplicatePersonError() throws Exception {
    ContentRequests.CreatePerson request = new ContentRequests.CreatePerson("John Doe");

    when(metadataService.createPerson("John Doe"))
        .thenThrow(new IllegalArgumentException("Person already exists: John Doe"));

    mockMvc
        .perform(
            post("/api/admin/content/people")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
        .andExpect(status().isBadRequest())
        .andExpect(jsonPath("$.message", containsString("Person already exists")));

    verify(metadataService).createPerson("John Doe");
  }

  @Test
  @DisplayName("POST /content/people should handle general errors")
  void createPerson_shouldHandleGeneralErrors() throws Exception {
    ContentRequests.CreatePerson request = new ContentRequests.CreatePerson("John Doe");

    when(metadataService.createPerson("John Doe"))
        .thenThrow(new RuntimeException("Database error"));

    mockMvc
        .perform(
            post("/api/admin/content/people")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.message").value("An unexpected error occurred"));

    verify(metadataService).createPerson("John Doe");
  }

  @Test
  @DisplayName("GET /content/images should return all images")
  void getAllImages_shouldReturnAllImages() throws Exception {
    PagedResponse<ContentModels.Image> response =
        new PagedResponse<>(testImages, testImages.size(), 1, 0, true);
    when(contentService.searchImages(any(ImageSearchRequest.class))).thenReturn(response);

    mockMvc
        .perform(get("/api/admin/content/images"))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.content", hasSize(1)))
        .andExpect(jsonPath("$.content[0].id", is(1)))
        .andExpect(jsonPath("$.content[0].title", is("Test Image")));

    verify(contentService).searchImages(any(ImageSearchRequest.class));
  }

  @Test
  @DisplayName("GET /content/images should page 50 at a time when size is omitted")
  void getAllImages_noSize_shouldDefaultToFifty() throws Exception {
    when(contentService.searchImages(any(ImageSearchRequest.class)))
        .thenReturn(new PagedResponse<>(testImages, testImages.size(), 1, 0, true));

    mockMvc.perform(get("/api/admin/content/images")).andExpect(status().isOk());

    ArgumentCaptor<ImageSearchRequest> captor = ArgumentCaptor.forClass(ImageSearchRequest.class);
    verify(contentService).searchImages(captor.capture());
    assertThat(captor.getValue().size()).isEqualTo(50);
    assertThat(captor.getValue().page()).isZero();
  }

  @Test
  @DisplayName(
      "GET /content/images should reject a size above 200 with 400 rather than clamping it")
  void getAllImages_sizeAboveMax_shouldReturnBadRequest() throws Exception {
    mockMvc
        .perform(get("/api/admin/content/images").param("size", "500"))
        .andExpect(status().isBadRequest());

    verify(contentService, never()).searchImages(any(ImageSearchRequest.class));
  }

  @Test
  @DisplayName("GET /content/images should reject a size below 1 with 400 rather than clamping it")
  void getAllImages_sizeBelowMin_shouldReturnBadRequest() throws Exception {
    mockMvc
        .perform(get("/api/admin/content/images").param("size", "0"))
        .andExpect(status().isBadRequest());

    verify(contentService, never()).searchImages(any(ImageSearchRequest.class));
  }

  @Test
  @DisplayName("GET /content/images should reject a negative page with 400")
  void getAllImages_negativePage_shouldReturnBadRequest() throws Exception {
    mockMvc
        .perform(get("/api/admin/content/images").param("page", "-1"))
        .andExpect(status().isBadRequest());

    verify(contentService, never()).searchImages(any(ImageSearchRequest.class));
  }

  @Test
  @DisplayName("GET /content/images should bind every filter parameter onto the search request")
  void getAllImages_shouldBindEveryFilterParameter() throws Exception {
    when(contentService.searchImages(any(ImageSearchRequest.class)))
        .thenReturn(new PagedResponse<>(testImages, testImages.size(), 1, 0, true));

    mockMvc
        .perform(
            get("/api/admin/content/images")
                .param("personIds", "1", "2")
                .param("tagIds", "3", "4")
                .param("cameraId", "5")
                .param("locationId", "6")
                .param("lensId", "7")
                .param("minRating", "4")
                .param("isFilm", "true")
                .param("blackAndWhite", "false")
                .param("captureStartDate", "2025-01-01")
                .param("captureEndDate", "2025-12-31")
                .param("page", "2")
                .param("size", "15"))
        .andExpect(status().isOk());

    ArgumentCaptor<ImageSearchRequest> captor = ArgumentCaptor.forClass(ImageSearchRequest.class);
    verify(contentService).searchImages(captor.capture());
    ImageSearchRequest request = captor.getValue();
    assertThat(request.personIds()).containsExactly(1L, 2L);
    assertThat(request.tagIds()).containsExactly(3L, 4L);
    assertThat(request.cameraId()).isEqualTo(5L);
    assertThat(request.locationId()).isEqualTo(6L);
    assertThat(request.lensId()).isEqualTo(7L);
    assertThat(request.minRating()).isEqualTo(4);
    assertThat(request.isFilm()).isTrue();
    assertThat(request.blackAndWhite()).isFalse();
    assertThat(request.captureStartDate()).isEqualTo(LocalDate.of(2025, 1, 1));
    assertThat(request.captureEndDate()).isEqualTo(LocalDate.of(2025, 12, 31));
    assertThat(request.page()).isEqualTo(2);
    assertThat(request.size()).isEqualTo(15);
  }

  @Test
  @DisplayName("GET /content/images should handle errors")
  void getAllImages_shouldHandleErrors() throws Exception {
    when(contentService.searchImages(any(ImageSearchRequest.class)))
        .thenThrow(new RuntimeException("Database error"));

    mockMvc.perform(get("/api/admin/content/images")).andExpect(status().isInternalServerError());

    verify(contentService).searchImages(any(ImageSearchRequest.class));
  }

  @Test
  @DisplayName("DELETE /content/images should delete images")
  void deleteImages_shouldDeleteImages() throws Exception {
    Map<String, List<Long>> request = Map.of("imageIds", List.of(1L, 2L));

    Map<String, Object> response = new HashMap<>();
    response.put("deletedIds", List.of(1L, 2L));
    response.put("message", "Images deleted successfully");

    when(contentService.deleteImages(any(List.class))).thenReturn(response);

    mockMvc
        .perform(
            delete("/api/admin/content/images")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
        .andExpect(status().isOk())
        .andExpect(jsonPath("$.deletedIds", hasSize(2)))
        .andExpect(jsonPath("$.message", is("Images deleted successfully")));

    verify(contentService).deleteImages(any(List.class));
  }

  @Test
  @DisplayName("DELETE /content/images should handle invalid request")
  void deleteImages_shouldHandleInvalidRequest() throws Exception {
    Map<String, List<Long>> request = Map.of("imageIds", List.of(999L));

    when(contentService.deleteImages(any(List.class)))
        .thenThrow(new ResourceNotFoundException("Image not found with ID: 999"));

    mockMvc
        .perform(
            delete("/api/admin/content/images")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
        .andExpect(status().isNotFound())
        .andExpect(jsonPath("$.message", containsString("Image not found")));

    verify(contentService).deleteImages(any(List.class));
  }

  @Test
  @DisplayName("DELETE /content/images should handle general errors")
  void deleteImages_shouldHandleGeneralErrors() throws Exception {
    Map<String, List<Long>> request = Map.of("imageIds", List.of(1L));

    when(contentService.deleteImages(any(List.class)))
        .thenThrow(new RuntimeException("Database error"));

    mockMvc
        .perform(
            delete("/api/admin/content/images")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.message").value("An unexpected error occurred"));

    verify(contentService).deleteImages(any(List.class));
  }

  @Test
  @DisplayName("POST /content/content should return 201 with the created text content")
  void createTextContent_serviceReturnsModel_returns201() throws Exception {
    ContentRequests.CreateTextContent request =
        new ContentRequests.CreateTextContent(1L, "Title", "Description", "Some text", null);
    ContentModels.Text created =
        new ContentModels.Text(
            9L,
            ContentType.TEXT,
            "Title",
            "Description",
            null,
            0,
            true,
            null,
            null,
            "Some text",
            "plain");

    when(contentService.createTextContent(any(ContentRequests.CreateTextContent.class)))
        .thenReturn(created);

    mockMvc
        .perform(
            post("/api/admin/content/content")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
        .andExpect(status().isCreated())
        .andExpect(jsonPath("$.id", is(9)))
        .andExpect(jsonPath("$.textContent", is("Some text")));

    verify(contentService).createTextContent(any(ContentRequests.CreateTextContent.class));
  }

  @Test
  @DisplayName("POST /content/content should return 500 when the service returns null")
  void createTextContent_serviceReturnsNull_returns500() throws Exception {
    ContentRequests.CreateTextContent request =
        new ContentRequests.CreateTextContent(1L, "Title", "Description", "Some text", null);

    when(contentService.createTextContent(any(ContentRequests.CreateTextContent.class)))
        .thenReturn(null);

    mockMvc
        .perform(
            post("/api/admin/content/content")
                .contentType(MediaType.APPLICATION_JSON)
                .content(objectMapper.writeValueAsString(request)))
        .andExpect(status().isInternalServerError())
        .andExpect(jsonPath("$.message").value("An unexpected error occurred"));

    verify(contentService).createTextContent(any(ContentRequests.CreateTextContent.class));
  }
}
