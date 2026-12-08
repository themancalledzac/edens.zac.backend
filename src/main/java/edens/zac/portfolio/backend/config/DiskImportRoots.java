package edens.zac.portfolio.backend.config;

import java.io.IOException;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;

/**
 * The folders a disk-import request may read from, set by {@code app.disk-import.allowed-roots}
 * (comma-separated). Every request path is resolved with {@link Path#toRealPath}, which follows
 * {@code ..} and symlinks, and must then sit under one root's real path. With no roots configured,
 * every path is refused.
 */
@Component
public class DiskImportRoots {

  private final List<String> roots;

  public DiskImportRoots(@Value("${app.disk-import.allowed-roots:}") String configuredRoots) {
    this.roots =
        Arrays.stream(configuredRoots.split(","))
            .map(String::trim)
            .filter(root -> !root.isEmpty())
            .toList();
  }

  /**
   * Turn a path from a request into a real path under a configured root.
   *
   * @throws IllegalArgumentException if the path is not absolute, does not exist, or resolves
   *     outside every root
   */
  public Path resolve(String requested) {
    Path real =
        Optional.ofNullable(requested)
            .filter(path -> path.startsWith("/"))
            .flatMap(this::realPath)
            .orElseThrow(() -> refused(requested));
    boolean underARoot =
        roots.stream().map(this::realPath).flatMap(Optional::stream).anyMatch(real::startsWith);
    if (!underARoot) {
      throw refused(requested);
    }
    return real;
  }

  private Optional<Path> realPath(String path) {
    try {
      return Optional.of(Path.of(path).toRealPath());
    } catch (IOException | InvalidPathException e) {
      return Optional.empty();
    }
  }

  private IllegalArgumentException refused(String requested) {
    return new IllegalArgumentException(
        "Path is not an existing file under app.disk-import.allowed-roots: " + requested);
  }
}
