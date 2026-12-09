package edens.zac.portfolio.backend.config;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class DiskImportRootsTest {

  @TempDir Path temp;

  private Path root;
  private Path outside;
  private Path inside;
  private Path secret;

  @BeforeEach
  void files() throws IOException {
    root = Files.createDirectories(temp.resolve("Photography"));
    outside = Files.createDirectories(temp.resolve("elsewhere"));
    inside = Files.writeString(Files.createDirectories(root.resolve("2026")).resolve("a.jpg"), "x");
    secret = Files.writeString(outside.resolve("secret.txt"), "s");
  }

  private DiskImportRoots roots(String configured) {
    return new DiskImportRoots(configured);
  }

  @Test
  void acceptsAFileUnderARoot() throws IOException {
    assertThat(roots(root.toString()).resolve(inside.toString())).isEqualTo(inside.toRealPath());
  }

  @Test
  void acceptsAFileUnderTheSecondRoot() throws IOException {
    assertThat(roots(outside + "," + root).resolve(inside.toString()))
        .isEqualTo(inside.toRealPath());
  }

  @Test
  void refusesAFileOutsideEveryRoot() {
    assertThatThrownBy(() -> roots(root.toString()).resolve(secret.toString()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void refusesADotDotPathThatLeavesTheRoot() {
    String escape = root + "/../elsewhere/secret.txt";

    assertThatThrownBy(() -> roots(root.toString()).resolve(escape))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void refusesASymlinkedFileThatPointsOutOfTheRoot() throws IOException {
    Path link = Files.createSymbolicLink(root.resolve("link.jpg"), secret);

    assertThatThrownBy(() -> roots(root.toString()).resolve(link.toString()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void refusesAFileUnderASymlinkedFolderThatPointsOutOfTheRoot() throws IOException {
    Path linkedDir = Files.createSymbolicLink(root.resolve("linked"), outside);

    assertThatThrownBy(
            () -> roots(root.toString()).resolve(linkedDir.resolve("secret.txt").toString()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void refusesASiblingFolderWhoseNameStartsWithTheRoot() throws IOException {
    Path sibling = Files.createDirectories(temp.resolve("Photography2"));
    Path file = Files.writeString(sibling.resolve("b.jpg"), "x");

    assertThatThrownBy(() -> roots(root.toString()).resolve(file.toString()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void refusesARelativePath() {
    assertThatThrownBy(() -> roots(root.toString()).resolve("2026/a.jpg"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void refusesAPathThatDoesNotExist() {
    assertThatThrownBy(() -> roots(root.toString()).resolve(root + "/missing.jpg"))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void refusesEverythingWhenNoRootIsConfigured() {
    assertThatThrownBy(() -> roots(" , ").resolve(inside.toString()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void refusesAFolderUnderARoot() {
    assertThatThrownBy(() -> roots(root.toString()).resolve(root.resolve("2026").toString()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @Test
  void refusesTheRootItself() {
    assertThatThrownBy(() -> roots(root.toString()).resolve(root.toString()))
        .isInstanceOf(IllegalArgumentException.class);
  }

  @ParameterizedTest
  @ValueSource(strings = {"/", " / ", "/tmp,/", "//"})
  void refusesToStartWithTheFilesystemRootAsARoot(String configured) {
    assertThatThrownBy(() -> roots(configured))
        .isInstanceOf(IllegalStateException.class)
        .hasMessageContaining("filesystem root");
  }

  @Test
  void ignoresARootThatDoesNotExist() throws IOException {
    DiskImportRoots configured = roots(temp.resolve("gone") + "," + root);

    assertThat(configured.resolve(inside.toString())).isEqualTo(inside.toRealPath());
  }
}
