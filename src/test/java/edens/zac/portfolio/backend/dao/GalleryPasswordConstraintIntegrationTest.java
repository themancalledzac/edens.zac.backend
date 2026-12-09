package edens.zac.portfolio.backend.dao;

import static org.assertj.core.api.Assertions.assertThatThrownBy;

import edens.zac.portfolio.backend.AbstractPostgresIntegrationTest;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;

/**
 * V64: an empty gallery password cannot be stored, so SQL's {@code gallery_password IS NULL} and
 * Java's {@code CollectionEntity.isPasswordSet} agree on every row.
 */
class GalleryPasswordConstraintIntegrationTest extends AbstractPostgresIntegrationTest {

  @Autowired private JdbcTemplate jdbc;

  @Test
  void emptyGalleryPassword_isRejected() {
    String slug = "pw-empty-" + UUID.randomUUID().toString().substring(0, 8);

    assertThatThrownBy(
            () ->
                jdbc.update(
                    "INSERT INTO collection (title, slug, visibility, is_client, is_blog,"
                        + " gallery_password) VALUES (?, ?, 'LISTED', false, false, '')",
                    slug,
                    slug))
        .isInstanceOf(DataIntegrityViolationException.class);
  }
}
