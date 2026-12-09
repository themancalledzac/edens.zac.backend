package edens.zac.portfolio.backend.controller.prod;

import static org.hamcrest.Matchers.containsString;
import static org.hamcrest.Matchers.not;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import edens.zac.portfolio.backend.AbstractPostgresIntegrationTest;
import edens.zac.portfolio.backend.config.GalleryAccessCookies;
import edens.zac.portfolio.backend.config.GlobalExceptionHandler;
import edens.zac.portfolio.backend.model.AuthPrincipal;
import edens.zac.portfolio.backend.services.ClientGalleryAuthService;
import jakarta.servlet.http.Cookie;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Nested;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.setup.MockMvcBuilders;

/**
 * Both download routes against real Postgres: every download needs a right (admin, a CLIENT grant
 * on a containing collection, or a gallery cookie for every protected collection that contains the
 * image). Presigning runs locally against the test credentials, so a {@code 302} needs no S3.
 *
 * <p>Rows live in the shared container, so every slug carries a random suffix.
 */
class DownloadAuthorizationIntegrationTest extends AbstractPostgresIntegrationTest {

  @Autowired private ContentDownloadControllerProd controller;
  @Autowired private GlobalExceptionHandler exceptionHandler;
  @Autowired private ClientGalleryAuthService clientGalleryAuthService;
  @Autowired private JdbcTemplate jdbc;

  private MockMvc mockMvc;

  @BeforeEach
  void setUp() {
    mockMvc =
        MockMvcBuilders.standaloneSetup(controller).setControllerAdvice(exceptionHandler).build();
  }

  @AfterEach
  void clearSecurityContext() {
    SecurityContextHolder.clearContext();
  }

  private static String unique(String prefix) {
    return prefix + "-" + UUID.randomUUID().toString().substring(0, 8);
  }

  private Long seedImage() {
    Long id =
        jdbc.queryForObject(
            "INSERT INTO content (content_type, created_at, updated_at)"
                + " VALUES ('IMAGE', NOW(), NOW()) RETURNING id",
            Long.class);
    jdbc.update(
        "INSERT INTO content_image (id, title, image_url_web, image_url_original)"
            + " VALUES (?, ?, ?, ?)",
        id,
        "dl-" + id,
        "https://test.cloudfront.net/Image/Web/2026/12/dl-" + id + ".webp",
        "https://test.cloudfront.net/Image/Full/2026/12/dl-" + id + ".jpg");
    return id;
  }

  private Long seedCollection(String slug, String visibility, String password) {
    jdbc.update(
        "INSERT INTO collection (title, slug, visibility, is_client, is_blog, gallery_password)"
            + " VALUES (?, ?, ?, false, false, ?)",
        slug,
        slug,
        visibility,
        password);
    return jdbc.queryForObject("SELECT id FROM collection WHERE slug = ?", Long.class, slug);
  }

  private void link(Long collectionId, Long contentId) {
    link(collectionId, contentId, true);
  }

  private void link(Long collectionId, Long contentId, boolean visible) {
    jdbc.update(
        "INSERT INTO collection_content (collection_id, content_id, order_index, visible)"
            + " VALUES (?, ?, 0, ?)",
        collectionId,
        contentId,
        visible);
  }

  private Long seedUserWithGrant(Long collectionId, String level) {
    Long userId =
        jdbc.queryForObject(
            "INSERT INTO users (name, webauthn_user_handle, status)"
                + " VALUES (?, gen_random_uuid(), 'ACTIVE') RETURNING id",
            Long.class,
            unique("dl-user"));
    Long roleId =
        jdbc.queryForObject(
            "INSERT INTO role (name) VALUES (?) RETURNING id", Long.class, unique("dl-role"));
    jdbc.update("INSERT INTO role_member (role_id, user_id) VALUES (?, ?)", roleId, userId);
    jdbc.update(
        "INSERT INTO role_collection (role_id, collection_id, level) VALUES (?, ?, ?)",
        roleId,
        collectionId,
        level);
    return userId;
  }

  private static void signIn(Long userId, boolean isAdmin) {
    var principal = new AuthPrincipal(userId, "dl@example.com", isAdmin, true);
    SecurityContextHolder.getContext()
        .setAuthentication(new UsernamePasswordAuthenticationToken(principal, null, List.of()));
  }

  private Cookie galleryCookie(String slug, String password) {
    return new Cookie(
        GalleryAccessCookies.cookieName(slug),
        clientGalleryAuthService.generateAccessToken(slug, password));
  }

  @Nested
  class ImageRoute {

    private String url(Long imageId) {
      return "/api/read/content/images/" + imageId + "/download?format=original";
    }

    @Test
    void anonymous_imageInHiddenCollection_isRefused() throws Exception {
      Long image = seedImage();
      link(seedCollection(unique("dl-hidden"), "HIDDEN", null), image);

      mockMvc.perform(get(url(image))).andExpect(status().isUnauthorized());
    }

    @Test
    void anonymous_imageInUnlistedCollection_isRefused() throws Exception {
      Long image = seedImage();
      link(seedCollection(unique("dl-unlisted"), "UNLISTED", null), image);

      mockMvc.perform(get(url(image))).andExpect(status().isUnauthorized());
    }

    @Test
    void anonymous_imageInListedCollection_isRefused() throws Exception {
      Long image = seedImage();
      link(seedCollection(unique("dl-listed"), "LISTED", null), image);

      mockMvc.perform(get(url(image))).andExpect(status().isUnauthorized());
    }

    @Test
    void anonymous_imageInNoCollection_isRefused() throws Exception {
      Long image = seedImage();

      mockMvc.perform(get(url(image))).andExpect(status().isUnauthorized());
    }

    @Test
    void generalGrant_isRefused() throws Exception {
      Long image = seedImage();
      Long collection = seedCollection(unique("dl-general"), "UNLISTED", null);
      link(collection, image);
      signIn(seedUserWithGrant(collection, "GENERAL"), false);

      mockMvc.perform(get(url(image))).andExpect(status().isUnauthorized());
    }

    @Test
    void clientGrant_downloads() throws Exception {
      Long image = seedImage();
      Long collection = seedCollection(unique("dl-client"), "HIDDEN", null);
      link(collection, image);
      signIn(seedUserWithGrant(collection, "CLIENT"), false);

      mockMvc.perform(get(url(image))).andExpect(status().isFound());
    }

    @Test
    void admin_downloadsAnImageInNoCollection() throws Exception {
      Long image = seedImage();
      signIn(999_001L, true);

      mockMvc.perform(get(url(image))).andExpect(status().isFound());
    }

    @Test
    void validGalleryCookie_downloads() throws Exception {
      Long image = seedImage();
      String slug = unique("dl-gallery");
      link(seedCollection(slug, "UNLISTED", "sunshine"), image);

      mockMvc
          .perform(get(url(image)).cookie(galleryCookie(slug, "sunshine")))
          .andExpect(status().isFound());
    }

    @Test
    void validGalleryCookie_alsoInAPublicWrapper_downloads() throws Exception {
      Long image = seedImage();
      String slug = unique("dl-gallery-wrapped");
      link(seedCollection(slug, "UNLISTED", "sunshine"), image);
      link(seedCollection(unique("dl-wrapper"), "LISTED", null), image);

      mockMvc
          .perform(get(url(image)).cookie(galleryCookie(slug, "sunshine")))
          .andExpect(status().isFound());
    }

    @Test
    void cookieForOneOfTwoProtectedGalleries_isRefused() throws Exception {
      Long image = seedImage();
      String unlocked = unique("dl-two-a");
      link(seedCollection(unlocked, "UNLISTED", "sunshine"), image);
      link(seedCollection(unique("dl-two-b"), "UNLISTED", "moonlight"), image);

      mockMvc
          .perform(get(url(image)).cookie(galleryCookie(unlocked, "sunshine")))
          .andExpect(status().isUnauthorized());
    }

    @Test
    void whitespacePasswordGallery_cookieHolderDownloads() throws Exception {
      Long image = seedImage();
      String slug = unique("dl-blank-pw");
      link(seedCollection(slug, "UNLISTED", "    "), image);

      mockMvc
          .perform(get(url(image)).cookie(galleryCookie(slug, "    ")))
          .andExpect(status().isFound());
    }

    @Test
    void hiddenMembership_grantsNothing() throws Exception {
      Long image = seedImage();
      Long collection = seedCollection(unique("dl-hidden-link"), "UNLISTED", null);
      link(collection, image, false);
      signIn(seedUserWithGrant(collection, "CLIENT"), false);

      mockMvc.perform(get(url(image))).andExpect(status().isUnauthorized());
    }
  }

  @Nested
  class CollectionRoute {

    private String url(String slug) {
      return "/api/read/collections/" + slug + "/download?format=web";
    }

    @Test
    void hiddenSlug_isNotFound() throws Exception {
      String slug = unique("dl-zip-hidden");
      link(seedCollection(slug, "HIDDEN", null), seedImage());

      mockMvc.perform(get(url(slug))).andExpect(status().isNotFound());
    }

    @Test
    void anonymous_listedCollection_isRefused() throws Exception {
      String slug = unique("dl-zip-listed");
      link(seedCollection(slug, "LISTED", null), seedImage());

      mockMvc.perform(get(url(slug))).andExpect(status().isUnauthorized());
    }

    @Test
    void imageIdOutsideTheCollection_isRefused() throws Exception {
      String slug = unique("dl-zip-member");
      Long collection = seedCollection(slug, "UNLISTED", null);
      Long member = seedImage();
      link(collection, member);
      Long foreign = seedImage();
      link(seedCollection(unique("dl-zip-other"), "LISTED", null), foreign);
      signIn(seedUserWithGrant(collection, "CLIENT"), false);

      mockMvc
          .perform(get(url(slug) + "&imageIds=" + member + "," + foreign))
          .andExpect(status().isNotFound());
    }

    @Test
    void clientGrant_downloadsASelectedImage() throws Exception {
      String slug = unique("dl-zip-client");
      Long collection = seedCollection(slug, "HIDDEN", null);
      Long image = seedImage();
      link(collection, image);
      signIn(seedUserWithGrant(collection, "CLIENT"), false);

      mockMvc.perform(get(url(slug) + "&imageIds=" + image)).andExpect(status().isFound());
    }

    @Test
    void validGalleryCookie_downloadsASelectedImage() throws Exception {
      String slug = unique("dl-zip-gallery");
      Long image = seedImage();
      link(seedCollection(slug, "UNLISTED", "sunshine"), image);

      mockMvc
          .perform(get(url(slug) + "&imageIds=" + image).cookie(galleryCookie(slug, "sunshine")))
          .andExpect(status().isFound());
    }

    @Test
    void anonymous_protectedGallery_memberForeignAndEmpty_allGet401() throws Exception {
      String slug = unique("dl-zip-oracle");
      Long member = seedImage();
      link(seedCollection(slug, "UNLISTED", "sunshine"), member);
      Long foreign = seedImage();
      link(seedCollection(unique("dl-zip-oracle-other"), "LISTED", null), foreign);
      String empty = unique("dl-zip-oracle-empty");
      seedCollection(empty, "UNLISTED", "sunshine");

      mockMvc.perform(get(url(slug) + "&imageIds=" + member)).andExpect(status().isUnauthorized());
      mockMvc.perform(get(url(slug) + "&imageIds=" + foreign)).andExpect(status().isUnauthorized());
      mockMvc.perform(get(url(empty))).andExpect(status().isUnauthorized());
    }

    @Test
    void wholeCollection_leavesHiddenImagesOut() throws Exception {
      String slug = unique("dl-zip-hidden-link");
      Long collection = seedCollection(slug, "UNLISTED", null);
      Long shown = seedImage();
      Long hidden = seedImage();
      link(collection, shown);
      link(collection, hidden, false);
      signIn(seedUserWithGrant(collection, "CLIENT"), false);

      mockMvc
          .perform(get(url(slug)))
          .andExpect(status().isFound())
          .andExpect(header().string("Location", containsString("dl-" + shown + ".webp")))
          .andExpect(header().string("Location", not(containsString("dl-" + hidden + "."))));
    }

    @Test
    void clientGrantOnAWrapperOnly_cannotZipTheGallery_butCanDownloadTheImage() throws Exception {
      String gallery = unique("dl-zip-wrapped-gallery");
      Long image = seedImage();
      link(seedCollection(gallery, "UNLISTED", null), image);
      Long wrapper = seedCollection(unique("dl-zip-wrapper"), "LISTED", null);
      link(wrapper, image);
      signIn(seedUserWithGrant(wrapper, "CLIENT"), false);

      mockMvc.perform(get(url(gallery))).andExpect(status().isUnauthorized());
      mockMvc
          .perform(get("/api/read/content/images/" + image + "/download?format=original"))
          .andExpect(status().isFound());
    }

    @Test
    void selectingAHiddenImage_isNotFound() throws Exception {
      String slug = unique("dl-zip-hidden-pick");
      Long collection = seedCollection(slug, "UNLISTED", null);
      Long hidden = seedImage();
      link(collection, hidden, false);
      signIn(seedUserWithGrant(collection, "CLIENT"), false);

      mockMvc.perform(get(url(slug) + "&imageIds=" + hidden)).andExpect(status().isNotFound());
    }
  }
}
