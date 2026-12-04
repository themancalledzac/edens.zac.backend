package edens.zac.portfolio.backend.services;

import static org.assertj.core.api.Assertions.assertThat;

import edens.zac.portfolio.backend.AbstractPostgresIntegrationTest;
import edens.zac.portfolio.backend.dao.CollectionRepository;
import edens.zac.portfolio.backend.entity.CollectionContentEntity;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * The membership lookup behind the download gate must return rows in collection-id order, not the
 * arbitrary order of an unordered join. Runs against real Postgres because the query is a
 * hand-written string. The gate itself is tested in {@code DownloadAuthorizationIntegrationTest}.
 *
 * <p>Rows live in the shared container, so every slug carries an s1- prefix.
 */
class ContentDownloadGateIntegrationTest extends AbstractPostgresIntegrationTest {

  @Autowired private CollectionRepository collectionRepository;
  @Autowired private JdbcTemplate jdbc;

  /** A bare IMAGE content row; the lookup joins collection_content only. */
  private Long seedImageContent() {
    return jdbc.queryForObject(
        "INSERT INTO content (content_type, created_at, updated_at)"
            + " VALUES ('IMAGE', NOW(), NOW()) RETURNING id",
        Long.class);
  }

  private Long seedCollection(String slug, String galleryPassword) {
    jdbc.update(
        "INSERT INTO collection (title, slug, visibility, is_client, is_blog,"
            + " gallery_password) VALUES (?, ?, 'LISTED', false, false, ?)",
        slug,
        slug,
        galleryPassword);
    return jdbc.queryForObject("SELECT id FROM collection WHERE slug = ?", Long.class, slug);
  }

  private void link(Long collectionId, Long contentId) {
    collectionRepository.saveContent(
        CollectionContentEntity.builder()
            .collectionId(collectionId)
            .contentId(contentId)
            .orderIndex(0)
            .visible(true)
            .build());
  }

  @Test
  void findContentByContentIdsIn_ordersByCollectionId() {
    Long contentId = seedImageContent();
    Long lower = seedCollection("s1-order-lower", null);
    Long higher = seedCollection("s1-order-higher", null);
    link(higher, contentId);
    link(lower, contentId);

    assertThat(collectionRepository.findContentByContentIdsIn(List.of(contentId)))
        .extracting(CollectionContentEntity::getCollectionId)
        .containsExactly(lower, higher);
  }
}
