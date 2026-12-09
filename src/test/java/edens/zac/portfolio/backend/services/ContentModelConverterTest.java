package edens.zac.portfolio.backend.services;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

import com.fasterxml.jackson.databind.ObjectMapper;
import edens.zac.portfolio.backend.dao.CollectionRepository;
import edens.zac.portfolio.backend.dao.ContentRepository;
import edens.zac.portfolio.backend.dao.LocationRepository;
import edens.zac.portfolio.backend.dao.PersonRepository;
import edens.zac.portfolio.backend.dao.TagRepository;
import edens.zac.portfolio.backend.entity.CollectionContentEntity;
import edens.zac.portfolio.backend.entity.CollectionEntity;
import edens.zac.portfolio.backend.entity.ContentCameraEntity;
import edens.zac.portfolio.backend.entity.ContentCollectionEntity;
import edens.zac.portfolio.backend.entity.ContentEntity;
import edens.zac.portfolio.backend.entity.ContentGifEntity;
import edens.zac.portfolio.backend.entity.ContentImageEntity;
import edens.zac.portfolio.backend.entity.ContentLensEntity;
import edens.zac.portfolio.backend.entity.ContentPersonEntity;
import edens.zac.portfolio.backend.entity.ContentTextEntity;
import edens.zac.portfolio.backend.entity.LocationEntity;
import edens.zac.portfolio.backend.entity.TagEntity;
import edens.zac.portfolio.backend.model.ContentModel;
import edens.zac.portfolio.backend.model.ContentModels;
import edens.zac.portfolio.backend.model.Records;
import edens.zac.portfolio.backend.types.CollectionVisibility;
import edens.zac.portfolio.backend.types.ContentType;
import edens.zac.portfolio.backend.types.FilmFormat;
import java.time.LocalDateTime;
import java.util.List;
import java.util.Map;
import java.util.Set;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;

@ExtendWith(MockitoExtension.class)
public class ContentModelConverterTest {

  @Mock private ContentRepository contentRepository;
  @Mock private CollectionRepository collectionRepository;
  @Mock private TagRepository tagRepository;
  @Mock private PersonRepository personRepository;
  @Mock private LocationRepository locationRepository;

  @InjectMocks private ContentModelConverter contentModelConverter;

  @BeforeEach
  void setUp() {
    lenient()
        .when(tagRepository.findContentTags(anyLong()))
        .thenReturn(java.util.Collections.emptyList());
  }

  @Test
  void convertImageModel() {
    ContentImageEntity entity = createContentImageEntity();
    LocationEntity locationEntity =
        LocationEntity.builder().id(1L).locationName("Test Location").build();
    when(locationRepository.findLocationsByContentIds(List.of(1L)))
        .thenReturn(Map.of(1L, List.of(locationEntity)));

    ContentModel result = contentModelConverter.convertRegularContentEntityToModel(entity);

    assertInstanceOf(ContentModels.Image.class, result);
    ContentModels.Image imageModel = (ContentModels.Image) result;
    assertEquals(entity.getId(), imageModel.id());
    assertEquals(entity.getContentType(), imageModel.contentType());
    assertEquals(entity.getTitle(), imageModel.title());
    assertEquals(entity.getImageWidth(), imageModel.imageWidth());
    assertEquals(entity.getImageHeight(), imageModel.imageHeight());
    assertEquals(entity.getIso(), imageModel.iso());
    assertEquals(entity.getAuthor(), imageModel.author());
    assertEquals(entity.getRating(), imageModel.rating());
    assertEquals(entity.getFStop(), imageModel.fStop());
    assertEquals(entity.getLens().getLensName(), imageModel.lens().name());
    assertEquals(entity.getBlackAndWhite(), imageModel.blackAndWhite());
    assertEquals(entity.getIsFilm(), imageModel.isFilm());
    assertEquals(entity.getShutterSpeed(), imageModel.shutterSpeed());
    assertEquals(entity.getCamera().getCameraName(), imageModel.camera().name());
    assertEquals(entity.getFocalLength(), imageModel.focalLength());
    assertNotNull(imageModel.locations());
    assertEquals(1, imageModel.locations().size());
    assertEquals("Test Location", imageModel.locations().get(0).name());
    assertEquals(1L, imageModel.locations().get(0).id());
    assertEquals(entity.getCaptureDate(), imageModel.captureDate());
  }

  @Test
  void convertImageModel_neverPublishesTheRawFileUrl() throws Exception {
    ContentImageEntity entity = createContentImageEntity();
    entity.setImageUrlRaw("https://cdn.example.com/Image/Raw/2026/12/DSC_0001.NEF");
    entity.setImageUrlOriginal("https://cdn.example.com/Image/Full/2026/12/DSC_0001.jpg");
    when(locationRepository.findLocationsByContentIds(List.of(1L))).thenReturn(Map.of());

    ContentModel result = contentModelConverter.convertRegularContentEntityToModel(entity);
    ObjectMapper mapper = new ObjectMapper();
    mapper.findAndRegisterModules();
    String json = mapper.writeValueAsString(result);

    assertFalse(json.contains("imageUrlRaw"), json);
    assertFalse(json.contains("Image/Raw/"), json);
    assertFalse(json.contains("Image/Full/"), json);
  }

  @Test
  void convertModel() {
    ContentTextEntity entity = createTextContentEntity();

    ContentModel result = contentModelConverter.convertRegularContentEntityToModel(entity);

    assertInstanceOf(ContentModels.Text.class, result);
    ContentModels.Text textModel = (ContentModels.Text) result;
    assertEquals(entity.getId(), textModel.id());
    assertEquals(entity.getContentType(), textModel.contentType());
    assertEquals(entity.getTextContent(), textModel.textContent());
    assertEquals(entity.getFormatType(), textModel.formatType());
  }

  @Test
  void convertGifModel() {
    ContentGifEntity entity = createContentGifEntity();

    ContentModel result = contentModelConverter.convertRegularContentEntityToModel(entity);

    assertInstanceOf(ContentModels.Gif.class, result);
    ContentModels.Gif gifModel = (ContentModels.Gif) result;
    assertEquals(entity.getId(), gifModel.id());
    assertEquals(entity.getContentType(), gifModel.contentType());
    assertEquals(entity.getTitle(), gifModel.title());
    assertEquals(entity.getGifUrl(), gifModel.gifUrl());
    assertEquals(entity.getThumbnailUrl(), gifModel.thumbnailUrl());
    assertEquals(entity.getWidth(), gifModel.width());
    assertEquals(entity.getHeight(), gifModel.height());
    assertEquals(entity.getAuthor(), gifModel.author());
    assertEquals(entity.getCreateDate(), gifModel.createDate());
  }

  @Test
  void convertEntityToModel_withUnknownBlockType_shouldThrowException() {
    ContentEntity entity = mock(ContentEntity.class);
    when(entity.getContentType()).thenReturn(null);

    Exception exception =
        assertThrows(
            IllegalArgumentException.class,
            () -> {
              contentModelConverter.convertRegularContentEntityToModel(entity);
            });
    assertTrue(exception.getMessage().contains("Unknown content type"));
  }

  @Test
  @DisplayName("convertEntityToModel reads the content row once, with no second typed fetch")
  void convertEntityToModel_textBlock_doesNotRefetchTypedRow() {
    ContentTextEntity text = createTextContentEntity();
    CollectionContentEntity joinEntry = new CollectionContentEntity();
    joinEntry.setId(500L);
    joinEntry.setContentId(text.getId());
    joinEntry.setOrderIndex(3);
    joinEntry.setVisible(true);

    when(contentRepository.findAllByIds(List.of(text.getId()))).thenReturn(List.of(text));

    ContentModel result = contentModelConverter.convertEntityToModel(joinEntry);

    assertInstanceOf(ContentModels.Text.class, result);
    ContentModels.Text textModel = (ContentModels.Text) result;
    assertEquals(text.getTextContent(), textModel.textContent());
    assertEquals(3, textModel.orderIndex());
    verify(contentRepository, times(1)).findAllByIds(List.of(text.getId()));
    verify(contentRepository, never()).findTextById(anyLong());
  }

  @Test
  @DisplayName("convertEntityToModel uses the pre-fetched collection block without re-fetching")
  void convertEntityToModel_collectionBlock_doesNotRefetchTypedRow() {
    CollectionEntity referenced = new CollectionEntity();
    referenced.setId(42L);
    referenced.setTitle("Smith Wedding");
    referenced.setSlug("smith-wedding");
    referenced.setVisibility(CollectionVisibility.UNLISTED);

    ContentCollectionEntity block = new ContentCollectionEntity();
    block.setId(77L);
    block.setContentType(ContentType.COLLECTION);
    block.setReferencedCollection(referenced);

    CollectionContentEntity joinEntry = new CollectionContentEntity();
    joinEntry.setId(501L);
    joinEntry.setContentId(77L);
    joinEntry.setOrderIndex(0);
    joinEntry.setVisible(true);

    when(contentRepository.findAllByIds(List.of(77L))).thenReturn(List.of(block));

    ContentModel result = contentModelConverter.convertEntityToModel(joinEntry);

    assertInstanceOf(ContentModels.Collection.class, result);
    assertEquals("smith-wedding", ((ContentModels.Collection) result).slug());
    verify(contentRepository, times(1)).findAllByIds(List.of(77L));
    verify(contentRepository, never()).findCollectionContentById(anyLong());
  }

  @Test
  @DisplayName("cameraEntityToCameraModel propagates isFilm and defaultFilmFormat for film cameras")
  void cameraEntityToCameraModel_filmCamera_propagatesFilmFields() {
    ContentCameraEntity filmCamera =
        ContentCameraEntity.builder()
            .id(10L)
            .cameraName("Hasselblad 500cm")
            .isFilm(true)
            .defaultFilmFormat(FilmFormat.MM_120)
            .build();

    Records.Camera result = ContentModelConverter.cameraEntityToCameraModel(filmCamera);

    assertEquals(10L, result.id());
    assertEquals("Hasselblad 500cm", result.name());
    assertTrue(result.isFilm());
    assertEquals(FilmFormat.MM_120, result.defaultFilmFormat());
  }

  @Test
  @DisplayName("cameraEntityToCameraModel defaults isFilm to false for digital cameras")
  void cameraEntityToCameraModel_digitalCamera_defaultsFilmFieldsCorrectly() {
    ContentCameraEntity digitalCamera =
        ContentCameraEntity.builder().id(20L).cameraName("Canon EOS R5").build();

    Records.Camera result = ContentModelConverter.cameraEntityToCameraModel(digitalCamera);

    assertEquals(20L, result.id());
    assertEquals("Canon EOS R5", result.name());
    assertFalse(result.isFilm());
    assertNull(result.defaultFilmFormat());
  }

  @Test
  void batchConvertImageEntitiesToModels_emptyList_returnsEmptyList() {
    List<ContentModels.Image> result =
        contentModelConverter.batchConvertImageEntitiesToModels(List.of());

    assertTrue(result.isEmpty());
    verifyNoInteractions(tagRepository, personRepository, locationRepository);
  }

  @Test
  void batchConvertImageEntitiesToModels_nullList_returnsEmptyList() {
    List<ContentModels.Image> result =
        contentModelConverter.batchConvertImageEntitiesToModels(null);

    assertTrue(result.isEmpty());
  }

  @Test
  void batchConvertImageEntitiesToModels_multipleEntities_batchLoadsRelatedData() {
    ContentImageEntity entity1 = createContentImageEntity();
    entity1.setId(10L);
    entity1.setTitle("Image One");
    LocationEntity loc100 = LocationEntity.builder().id(100L).locationName("Seattle").build();
    entity1.setLocations(Set.of(loc100));

    ContentImageEntity entity2 = createContentImageEntity();
    entity2.setId(20L);
    entity2.setTitle("Image Two");
    LocationEntity loc200 = LocationEntity.builder().id(200L).locationName("Portland").build();
    entity2.setLocations(Set.of(loc200));

    List<Long> contentIds = List.of(10L, 20L);

    TagEntity tag1 = new TagEntity("landscape");
    tag1.setId(1L);
    TagEntity tag2 = new TagEntity("portrait");
    tag2.setId(2L);

    ContentPersonEntity person1 = new ContentPersonEntity("Alice");
    person1.setId(1L);

    when(tagRepository.findTagsByContentIds(contentIds))
        .thenReturn(Map.of(10L, List.of(tag1), 20L, List.of(tag2)));
    when(personRepository.findPeopleByContentIds(contentIds))
        .thenReturn(Map.of(10L, List.of(person1)));
    when(locationRepository.findLocationsByContentIds(contentIds))
        .thenReturn(Map.of(10L, List.of(loc100), 20L, List.of(loc200)));

    List<ContentModels.Image> result =
        contentModelConverter.batchConvertImageEntitiesToModels(List.of(entity1, entity2));

    assertEquals(2, result.size());

    ContentModels.Image model1 = result.get(0);
    assertEquals(10L, model1.id());
    assertEquals("Image One", model1.title());
    assertEquals(1, model1.locations().size());
    assertEquals("Seattle", model1.locations().get(0).name());
    assertEquals(1, model1.tags().size());
    assertEquals("landscape", model1.tags().get(0).name());
    assertEquals(1, model1.people().size());
    assertEquals("Alice", model1.people().get(0).name());

    ContentModels.Image model2 = result.get(1);
    assertEquals(20L, model2.id());
    assertEquals("Image Two", model2.title());
    assertEquals(1, model2.locations().size());
    assertEquals("Portland", model2.locations().get(0).name());
    assertEquals(1, model2.tags().size());
    assertEquals("portrait", model2.tags().get(0).name());
    assertTrue(model2.people().isEmpty());

    verify(tagRepository).findTagsByContentIds(contentIds);
    verify(personRepository).findPeopleByContentIds(contentIds);
    verify(locationRepository).findLocationsByContentIds(contentIds);
  }

  @Test
  void buildImageModelWithBatchData_nullEntity_returnsNull() {
    ContentModels.Image result =
        contentModelConverter.buildImageModelWithBatchData(
            null, null, null, Map.of(), Map.of(), Map.of());

    assertNull(result);
  }

  @Test
  void buildImageModelWithBatchData_withOrderIndexAndVisible_populatesFields() {
    ContentImageEntity entity = createContentImageEntity();
    entity.setLocations(Set.of());

    TagEntity tag = new TagEntity("nature");
    tag.setId(1L);
    ContentPersonEntity person = new ContentPersonEntity("Bob");
    person.setId(1L);

    Map<Long, List<TagEntity>> tagMap = Map.of(entity.getId(), List.of(tag));
    Map<Long, List<ContentPersonEntity>> peopleMap = Map.of(entity.getId(), List.of(person));

    ContentModels.Image result =
        contentModelConverter.buildImageModelWithBatchData(
            entity, 3, true, tagMap, peopleMap, Map.of());

    assertEquals(3, result.orderIndex());
    assertEquals(true, result.visible());
    assertTrue(result.locations().isEmpty());
    assertEquals(1, result.tags().size());
    assertEquals("nature", result.tags().get(0).name());
    assertEquals(1, result.people().size());
    assertEquals("Bob", result.people().get(0).name());
  }

  @Test
  void buildImageModelWithBatchData_noMatchingRelatedData_returnsEmptyCollections() {
    ContentImageEntity entity = createContentImageEntity();
    entity.setId(99L);
    entity.setLocations(Set.of());

    ContentModels.Image result =
        contentModelConverter.buildImageModelWithBatchData(
            entity, null, null, Map.of(), Map.of(), Map.of());

    assertTrue(result.tags().isEmpty());
    assertTrue(result.people().isEmpty());
    assertTrue(result.locations().isEmpty());
  }

  private ContentImageEntity createContentImageEntity() {
    ContentImageEntity entity = new ContentImageEntity();
    entity.setId(1L);
    entity.setContentType(ContentType.IMAGE);
    entity.setCreatedAt(LocalDateTime.now());
    entity.setUpdatedAt(LocalDateTime.now());
    entity.setTitle("Test Image");
    entity.setImageWidth(800);
    entity.setImageHeight(600);
    entity.setIso(100);
    entity.setAuthor("Test Author");
    entity.setRating(5);
    entity.setFStop("f/2.8");
    entity.setLens(new ContentLensEntity("Test Lens"));
    entity.setBlackAndWhite(false);
    entity.setIsFilm(false);
    entity.setShutterSpeed("1/125");
    entity.setCamera(new ContentCameraEntity("Test Camera"));
    entity.setFocalLength("50mm");
    entity.setLocations(
        Set.of(LocationEntity.builder().id(1L).locationName("Test Location").build()));
    entity.setImageUrlWeb("https://example.com/image.jpg");
    entity.setCaptureDate(LocalDateTime.of(2023, 1, 1, 0, 0));
    entity.setOriginalFilename("test-image.jpg");
    return entity;
  }

  private ContentTextEntity createTextContentEntity() {
    ContentTextEntity entity = new ContentTextEntity();
    entity.setId(2L);
    entity.setContentType(ContentType.TEXT);
    entity.setCreatedAt(LocalDateTime.now());
    entity.setUpdatedAt(LocalDateTime.now());
    entity.setTextContent("This is test content");
    entity.setFormatType("markdown");
    return entity;
  }

  @Test
  @DisplayName(
      "Batch collection block carries isPasswordProtected from the hydrated referenced row")
  void buildCollectionModelWithBatchData_reportsPasswordProtection() {
    CollectionEntity stub = new CollectionEntity();
    stub.setId(30L);

    ContentCollectionEntity block = new ContentCollectionEntity();
    block.setId(9L);
    block.setReferencedCollection(stub);

    CollectionEntity protectedRow = new CollectionEntity();
    protectedRow.setId(30L);
    protectedRow.setTitle("Smith Wedding");
    protectedRow.setSlug("smith-wedding");
    protectedRow.setVisibility(CollectionVisibility.UNLISTED);
    protectedRow.setGalleryPassword("sunshine");

    ContentModels.Collection model =
        contentModelConverter.buildCollectionModelWithBatchData(
            block, null, Map.of(30L, protectedRow), Map.of(), Map.of(), Map.of(), Map.of());

    assertTrue(model.isPasswordProtected());
    assertEquals("smith-wedding", model.slug());
  }

  @Test
  @DisplayName("Batch collection block reports an unprotected referenced row as not protected")
  void buildCollectionModelWithBatchData_unprotectedReportsFalse() {
    CollectionEntity stub = new CollectionEntity();
    stub.setId(31L);

    ContentCollectionEntity block = new ContentCollectionEntity();
    block.setId(10L);
    block.setReferencedCollection(stub);

    CollectionEntity openRow = new CollectionEntity();
    openRow.setId(31L);
    openRow.setTitle("Iceland");
    openRow.setSlug("iceland");
    openRow.setVisibility(CollectionVisibility.LISTED);

    ContentModels.Collection model =
        contentModelConverter.buildCollectionModelWithBatchData(
            block, null, Map.of(31L, openRow), Map.of(), Map.of(), Map.of(), Map.of());

    assertFalse(model.isPasswordProtected());
  }

  private ContentGifEntity createContentGifEntity() {
    ContentGifEntity entity = new ContentGifEntity();
    entity.setId(4L);
    entity.setContentType(ContentType.GIF);
    entity.setCreatedAt(LocalDateTime.now());
    entity.setUpdatedAt(LocalDateTime.now());
    entity.setTitle("Test GIF");
    entity.setGifUrl("https://example.com/test.gif");
    entity.setThumbnailUrl("https://example.com/test-thumbnail.jpg");
    entity.setWidth(400);
    entity.setHeight(300);
    entity.setAuthor("Test Author");
    entity.setCreateDate("2023-01-01");
    return entity;
  }
}
