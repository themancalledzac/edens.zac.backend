package edens.zac.portfolio.backend.services;

import edens.zac.portfolio.backend.config.CurrentUser;
import edens.zac.portfolio.backend.config.GalleryAccessCookies;
import edens.zac.portfolio.backend.dao.CollectionRepository;
import edens.zac.portfolio.backend.entity.CollectionContentEntity;
import edens.zac.portfolio.backend.entity.CollectionEntity;
import edens.zac.portfolio.backend.model.AuthPrincipal;
import jakarta.servlet.http.HttpServletRequest;
import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import java.util.stream.Collectors;
import lombok.RequiredArgsConstructor;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Decides whether the current caller may download images. Both download routes use it.
 *
 * <p>An image downloads when the caller is an admin, holds CLIENT or higher on a collection that
 * contains it, or holds a valid gallery cookie for every password-protected collection that
 * contains it, with at least one such collection. Everything else is refused, including an image in
 * no collection and an anonymous caller on a LISTED collection. A membership marked {@code visible
 * = false} counts as no membership.
 */
@Service
@RequiredArgsConstructor
public class DownloadAccessService {

  private final CollectionRepository collectionRepository;
  private final CollectionAccessService collectionAccessService;
  private final ClientGalleryAuthService clientGalleryAuthService;

  /**
   * True when the current caller has a download right on the collection itself: admin, CLIENT or
   * higher on it, or a valid cookie for its password. The ZIP route asks this before it says
   * anything about the collection's images, so a caller without a right learns nothing from it.
   */
  @Transactional(readOnly = true)
  public boolean canDownloadCollection(CollectionEntity collection, HttpServletRequest request) {
    AuthPrincipal principal = CurrentUser.principal();
    if (AuthPrincipal.isRealUser(principal) && principal.isAdmin()) {
      return true;
    }
    if (hasClientGrant(principal, collection.getId())) {
      return true;
    }
    return collection.isPasswordProtected() && hasValidCookie(request, collection);
  }

  /** True when the current caller may download this image. */
  @Transactional(readOnly = true)
  public boolean canDownloadImage(Long imageId, HttpServletRequest request) {
    return canDownloadImages(List.of(imageId), request);
  }

  /** True when the current caller may download every one of these images; false when empty. */
  @Transactional(readOnly = true)
  public boolean canDownloadImages(Collection<Long> imageIds, HttpServletRequest request) {
    if (imageIds.isEmpty()) {
      return false;
    }
    AuthPrincipal principal = CurrentUser.principal();
    if (AuthPrincipal.isRealUser(principal) && principal.isAdmin()) {
      return true;
    }
    Map<Long, Set<Long>> collectionIdsByImage =
        collectionRepository.findContentByContentIdsIn(List.copyOf(imageIds)).stream()
            .filter(row -> row.getCollectionId() != null && Boolean.TRUE.equals(row.getVisible()))
            .collect(
                Collectors.groupingBy(
                    CollectionContentEntity::getContentId,
                    Collectors.mapping(
                        CollectionContentEntity::getCollectionId, Collectors.toSet())));
    List<Long> collectionIds =
        collectionIdsByImage.values().stream().flatMap(Set::stream).distinct().toList();
    Map<Long, CollectionEntity> collections =
        collectionRepository.findByIds(collectionIds).stream()
            .collect(Collectors.toMap(CollectionEntity::getId, Function.identity()));

    Map<Long, Boolean> clientGrants = new HashMap<>();
    Map<Long, Boolean> cookieGrants = new HashMap<>();
    for (Long imageId : imageIds) {
      List<CollectionEntity> parents =
          collectionIdsByImage.getOrDefault(imageId, Set.of()).stream()
              .map(collections::get)
              .filter(Objects::nonNull)
              .toList();
      boolean viaRole =
          parents.stream()
              .anyMatch(
                  c ->
                      clientGrants.computeIfAbsent(c.getId(), id -> hasClientGrant(principal, id)));
      if (viaRole) {
        continue;
      }
      List<CollectionEntity> protectedParents =
          parents.stream().filter(CollectionEntity::isPasswordProtected).toList();
      boolean viaCookie =
          !protectedParents.isEmpty()
              && protectedParents.stream()
                  .allMatch(
                      c ->
                          cookieGrants.computeIfAbsent(
                              c.getId(), id -> hasValidCookie(request, c)));
      if (!viaCookie) {
        return false;
      }
    }
    return true;
  }

  private boolean hasClientGrant(AuthPrincipal principal, Long collectionId) {
    return AuthPrincipal.isRealUser(principal)
        && collectionAccessService.isClient(principal, collectionId);
  }

  private boolean hasValidCookie(HttpServletRequest request, CollectionEntity collection) {
    return GalleryAccessCookies.hasValidAccess(
        request, collection.getSlug(), collection.getGalleryPassword(), clientGalleryAuthService);
  }
}
