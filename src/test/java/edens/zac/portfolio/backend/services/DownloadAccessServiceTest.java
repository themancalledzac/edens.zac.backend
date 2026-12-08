package edens.zac.portfolio.backend.services;

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.lenient;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

import edens.zac.portfolio.backend.dao.CollectionRepository;
import edens.zac.portfolio.backend.entity.CollectionContentEntity;
import edens.zac.portfolio.backend.entity.CollectionEntity;
import edens.zac.portfolio.backend.model.AuthPrincipal;
import edens.zac.portfolio.backend.types.CollectionVisibility;
import jakarta.servlet.http.Cookie;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.InjectMocks;
import org.mockito.Mock;
import org.mockito.junit.jupiter.MockitoExtension;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.context.SecurityContextHolder;

/**
 * Rule-level tests for {@link DownloadAccessService}: role grants, the admin, per-slug and
 * password-fingerprint cookies, and the fail-closed rule across several protected galleries.
 */
@ExtendWith(MockitoExtension.class)
class DownloadAccessServiceTest {

  private static final AuthPrincipal MEMBER = AuthPrincipal.client(7L, "c@example.com", true);
  private static final String FINGERPRINT = "fp-sunshine";

  @Mock private CollectionRepository collectionRepository;
  @Mock private CollectionAccessService collectionAccessService;
  @Mock private ClientGalleryAuthService clientGalleryAuthService;

  @InjectMocks private DownloadAccessService service;

  private final MockHttpServletRequest request = new MockHttpServletRequest();

  @AfterEach
  void clearSecurityContext() {
    SecurityContextHolder.clearContext();
  }

  private static void signIn(AuthPrincipal principal) {
    SecurityContextHolder.getContext()
        .setAuthentication(new UsernamePasswordAuthenticationToken(principal, null, List.of()));
  }

  private static CollectionEntity collection(Long id, String slug, String password) {
    return CollectionEntity.builder()
        .id(id)
        .title(slug)
        .slug(slug)
        .visibility(CollectionVisibility.UNLISTED)
        .galleryPassword(password)
        .build();
  }

  /** Stub the membership rows for one image and the collections they point at. */
  private void imageIn(Long imageId, CollectionEntity... parents) {
    List<CollectionContentEntity> rows = new ArrayList<>();
    for (CollectionEntity parent : parents) {
      rows.add(
          CollectionContentEntity.builder()
              .collectionId(parent.getId())
              .contentId(imageId)
              .build());
    }
    when(collectionRepository.findContentByContentIdsIn(List.of(imageId))).thenReturn(rows);
    if (parents.length > 0) {
      when(collectionRepository.findByIds(any())).thenReturn(List.of(parents));
    }
  }

  @Test
  void admin_isAllowedWithoutLookingAtCollections() {
    signIn(new AuthPrincipal(1L, "admin@example.com", true, true));

    assertThat(service.canDownloadImage(10L, request)).isTrue();

    verify(collectionRepository, never()).findContentByContentIdsIn(any());
  }

  @Test
  void flyby_isTreatedAsAnonymous() {
    signIn(AuthPrincipal.flyby(3L));
    imageIn(10L, collection(2L, "open", null));

    assertThat(service.canDownloadImage(10L, request)).isFalse();

    verify(collectionAccessService, never()).isClient(any(), any());
  }

  @Test
  void clientGrant_onAnUnprotectedCollection_isAllowed() {
    signIn(MEMBER);
    imageIn(10L, collection(2L, "open", null));
    when(collectionAccessService.isClient(MEMBER, 2L)).thenReturn(true);

    assertThat(service.canDownloadImage(10L, request)).isTrue();
  }

  @Test
  void clientGrant_onTheProtectedGallery_reachedThroughAPublicWrapper_isAllowed() {
    signIn(MEMBER);
    imageIn(10L, collection(2L, "open", null), collection(1L, "smith-wedding", "sunshine"));
    when(collectionAccessService.isClient(MEMBER, 1L)).thenReturn(true);

    assertThat(service.canDownloadImage(10L, request)).isTrue();
  }

  @Test
  void noGrantAndNoCookie_isRefused() {
    signIn(MEMBER);
    imageIn(10L, collection(1L, "smith-wedding", "sunshine"));
    when(collectionAccessService.isClient(MEMBER, 1L)).thenReturn(false);

    assertThat(service.canDownloadImage(10L, request)).isFalse();
  }

  @Test
  void anonymous_onlyUnprotectedParents_isRefused() {
    imageIn(10L, collection(2L, "open", null));

    assertThat(service.canDownloadImage(10L, request)).isFalse();
  }

  @Test
  void anonymous_whitespacePassword_withoutCookie_isRefused() {
    imageIn(10L, collection(2L, "blank", " "));

    assertThat(service.canDownloadImage(10L, request)).isFalse();
  }

  @Test
  void whitespacePassword_cookieHolder_isAllowed() {
    imageIn(10L, collection(2L, "blank", "    "));
    request.setCookies(new Cookie("gallery_access_blank", "tok"));
    when(clientGalleryAuthService.validateAccessToken("blank", "tok")).thenReturn(true);

    assertThat(service.canDownloadImage(10L, request)).isTrue();
  }

  @Test
  void hiddenMembership_grantsNothing() {
    signIn(MEMBER);
    when(collectionRepository.findContentByContentIdsIn(List.of(10L)))
        .thenReturn(
            List.of(
                CollectionContentEntity.builder()
                    .collectionId(2L)
                    .contentId(10L)
                    .visible(false)
                    .build()));

    assertThat(service.canDownloadImage(10L, request)).isFalse();

    verify(collectionAccessService, never()).isClient(any(), any());
  }

  @Test
  void collection_admin_isAllowed() {
    signIn(new AuthPrincipal(1L, "admin@example.com", true, true));

    assertThat(service.canDownloadCollection(collection(2L, "open", null), request)).isTrue();
  }

  @Test
  void collection_clientGrant_isAllowed() {
    signIn(MEMBER);
    when(collectionAccessService.isClient(MEMBER, 2L)).thenReturn(true);

    assertThat(service.canDownloadCollection(collection(2L, "open", null), request)).isTrue();
  }

  @Test
  void collection_cookieForItsPassword_isAllowed() {
    request.setCookies(new Cookie("gallery_access_smith-wedding", "tok"));
    when(clientGalleryAuthService.validateAccessToken("smith-wedding", "tok")).thenReturn(true);

    assertThat(service.canDownloadCollection(collection(1L, "smith-wedding", "sunshine"), request))
        .isTrue();
  }

  @Test
  void collection_anonymous_isRefused_withOrWithoutAPassword() {
    assertThat(service.canDownloadCollection(collection(2L, "open", null), request)).isFalse();
    assertThat(service.canDownloadCollection(collection(1L, "smith-wedding", "sunshine"), request))
        .isFalse();
  }

  @Test
  void orphanImage_isRefused() {
    imageIn(10L);

    assertThat(service.canDownloadImage(10L, request)).isFalse();
  }

  @Test
  void perSlugCookie_isAllowed() {
    imageIn(10L, collection(1L, "smith-wedding", "sunshine"));
    request.setCookies(new Cookie("gallery_access_smith-wedding", "tok"));
    when(clientGalleryAuthService.validateAccessToken("smith-wedding", "tok")).thenReturn(true);

    assertThat(service.canDownloadImage(10L, request)).isTrue();
  }

  @Test
  void fingerprintCookieFromTheParent_unlocksAPropagatedChild() {
    imageIn(10L, collection(5L, "smith-wedding-prints", "sunshine"));
    request.setCookies(new Cookie("gallery_access_pw_" + FINGERPRINT, "pw-tok"));
    when(clientGalleryAuthService.passwordFingerprint("sunshine")).thenReturn(FINGERPRINT);
    when(clientGalleryAuthService.validatePasswordAccessToken("sunshine", "pw-tok"))
        .thenReturn(true);

    assertThat(service.canDownloadImage(10L, request)).isTrue();
  }

  @Test
  void fingerprintCookieForADifferentPassword_isRefused() {
    imageIn(10L, collection(5L, "smith-wedding-prints", "sunshine"));
    request.setCookies(new Cookie("gallery_access_pw_fp-moonlight", "pw-tok"));
    when(clientGalleryAuthService.passwordFingerprint("sunshine")).thenReturn(FINGERPRINT);

    assertThat(service.canDownloadImage(10L, request)).isFalse();
  }

  @Test
  void cookieForOneOfTwoProtectedGalleries_isRefused() {
    imageIn(
        10L,
        collection(5L, "smith-wedding-prints", "sunshine"),
        collection(3L, "jones-wedding", "moonlight"));
    request.setCookies(new Cookie("gallery_access_pw_" + FINGERPRINT, "pw-tok"));
    lenient()
        .when(clientGalleryAuthService.passwordFingerprint("sunshine"))
        .thenReturn(FINGERPRINT);
    lenient()
        .when(clientGalleryAuthService.validatePasswordAccessToken("sunshine", "pw-tok"))
        .thenReturn(true);
    lenient()
        .when(clientGalleryAuthService.passwordFingerprint("moonlight"))
        .thenReturn("fp-moonlight");

    assertThat(service.canDownloadImage(10L, request)).isFalse();
  }

  @Test
  void manyImages_oneRefused_refusesTheWholeSet() {
    signIn(MEMBER);
    CollectionEntity open = collection(2L, "open", null);
    CollectionEntity other = collection(4L, "other", null);
    when(collectionRepository.findContentByContentIdsIn(any()))
        .thenReturn(
            List.of(
                CollectionContentEntity.builder().collectionId(2L).contentId(10L).build(),
                CollectionContentEntity.builder().collectionId(4L).contentId(11L).build()));
    when(collectionRepository.findByIds(any())).thenReturn(List.of(open, other));
    when(collectionAccessService.isClient(MEMBER, 2L)).thenReturn(true);
    when(collectionAccessService.isClient(eq(MEMBER), eq(4L))).thenReturn(false);

    assertThat(service.canDownloadImages(List.of(10L, 11L), request)).isFalse();
  }

  @Test
  void emptySet_isRefused() {
    assertThat(service.canDownloadImages(List.of(), request)).isFalse();
  }
}
