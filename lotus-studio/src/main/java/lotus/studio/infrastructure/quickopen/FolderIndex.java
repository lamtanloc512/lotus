package lotus.studio.infrastructure.quickopen;

import jakarta.inject.Singleton;
import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.List;
import lotus.studio.application.Performer;
import lotus.studio.application.quickopen.IndexFolder;
import lotus.studio.domain.quickopen.Ignored;

/**
 * Walks a folder for Go to File: every file under it, up to the request's limit, skipping the
 * folders {@link Ignored} leaves out without entering them, and the files it leaves out. Links are
 * not followed. Performs {@link IndexFolder}.
 *
 * <p>Engine (OOP shell): reads the disk; holds nothing.
 */
@Singleton
public final class FolderIndex implements Performer<IndexFolder> {

  @Override
  public Class<IndexFolder> performs() {
    return IndexFolder.class;
  }

  @Override
  public List<Path> perform(IndexFolder request) throws IOException {
    var root = request.root().toAbsolutePath().normalize();
    var out = new ArrayList<Path>();
    Files.walkFileTree(
        root,
        new SimpleFileVisitor<>() {
          @Override
          public FileVisitResult preVisitDirectory(Path dir, BasicFileAttributes attrs) {
            return !dir.equals(root) && Ignored.folder(relative(root, dir))
                ? FileVisitResult.SKIP_SUBTREE
                : FileVisitResult.CONTINUE;
          }

          @Override
          public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) {
            if (attrs.isRegularFile() && !Ignored.file(relative(root, file))) {
              out.add(file);
            }
            return out.size() >= request.limit()
                ? FileVisitResult.TERMINATE
                : FileVisitResult.CONTINUE;
          }

          @Override
          public FileVisitResult visitFileFailed(Path file, IOException e) {
            return FileVisitResult.CONTINUE;
          }
        });
    return List.copyOf(out);
  }

  private static String relative(Path root, Path p) {
    return root.relativize(p).toString().replace('\\', '/');
  }
}
