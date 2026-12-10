package lotus.studio.infrastructure.git;

import jakarta.inject.Inject;
import jakarta.inject.Singleton;
import java.io.IOException;
import lotus.api.Rope;
import lotus.git.Git;
import lotus.studio.application.Performer;
import lotus.studio.application.git.ReadBase;
import lotus.studio.domain.git.Base;
import lotus.studio.domain.git.GitRules;

/**
 * Performs {@link ReadBase}: the file's text in HEAD ({@code git show HEAD:path}), its line breaks
 * made {@code \n}, and the exact marks of the buffer against it; nothing for a file outside any
 * repository, binary or too large.
 *
 * <p>Engine (OOP shell): runs git on the command's thread.
 */
@Singleton
public final class BaseReader implements Performer<ReadBase> {

  private final Gits gits;

  @Inject
  public BaseReader(Gits gits) {
    this.gits = gits;
  }

  @Override
  public Class<ReadBase> performs() {
    return ReadBase.class;
  }

  @Override
  public Base.Answer perform(ReadBase request) throws IOException {
    var git = gits.port();
    var file = request.file();
    var text = request.text();
    if (text.length() > GitRules.MAX_CHARS || file.toAbsolutePath().getParent() == null) {
      return new Base.Unfit();
    }
    var root = git.root(file.toAbsolutePath().getParent());
    if (root.isEmpty()) {
      return new Base.Unfit();
    }
    var real = root.get().toRealPath();
    var path = file.toRealPath();
    if (!path.startsWith(real)) {
      return new Base.Unfit();
    }
    var base =
        git.show(root.get(), Git.Rev.HEAD, real.relativize(path).toString().replace('\\', '/'));
    if (base.isEmpty()) {
      return new Base.Absent();
    }
    if (base.get().length() > GitRules.MAX_CHARS || base.get().indexOf('\0') >= 0) {
      return new Base.Unfit();
    }
    var normal = base.get().replace("\r\n", "\n").replace('\r', '\n');
    return new Base.Found(Rope.of(normal), GitRules.marks(normal, text));
  }
}
