package lotus.git;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * A link to lines of a file on the web page of the repository's host, at one commit, so the link
 * keeps showing the same lines whatever the branch does after. Pure: it reads text and writes text.
 *
 * <p>The remote's address is read in the forms git takes: {@code
 * https://[user[:token]@]host[:port]/path[.git]}, {@code http://}, {@code
 * ssh://[user@]host[:port]/path[.git]}, {@code git://}, and the short form {@code
 * [user@]host:path[.git]}. The user name and token are never copied into the link, and the port is
 * kept only for {@code http} and {@code https} (an ssh port is not the web server's). Addresses in
 * a URL form are percent-decoded, the short form is taken as written; both are percent-encoded
 * again in the link. The link is {@code https} unless the address is {@code http} and the host is
 * not one of the three public ones.
 *
 * <p>Hosts, and the web form each writes (a path is {@code owner/repo}, GitLab's may have groups in
 * front):
 *
 * <ul>
 *   <li><b>GitHub</b>, {@code github.com} and hosts whose first label is {@code github}
 *       (Enterprise): {@code https://host/owner/repo/blob/COMMIT/path#L12-L20}, one line {@code
 *       #L12}.
 *   <li><b>GitLab</b>, {@code gitlab.com} and hosts whose first label is {@code gitlab}: {@code
 *       https://host/group/sub/project/-/blob/COMMIT/path#L12-20}, one line {@code #L12}.
 *   <li><b>Bitbucket</b> (Cloud), {@code bitbucket.org}: {@code
 *       https://bitbucket.org/workspace/repo/src/COMMIT/path#lines-12:20}, one line {@code
 *       #lines-12}.
 * </ul>
 *
 * Any other host has no permalink: {@link #of} gives nothing and {@link #host} says which host it
 * was.
 *
 * <p>Laws ({@code PermalinkLawsTest}): the link is a valid {@code https} (or {@code http}) URL
 * whatever characters the file's path has, its path component decodes back to the repository's
 * path, the commit and the file's path, and its fragment names exactly the lines asked for; the
 * same address in any of its forms gives the same link.
 */
public final class Permalink {

  private Permalink() {}

  /** A host that writes lines of files its own way. */
  public enum Site {
    GITHUB("blob"),
    GITLAB("-/blob"),
    BITBUCKET("src");

    private final String view;

    Site(String view) {
      this.view = view;
    }

    /** The fragment naming lines {@code first} to {@code last} (the same, for one line). */
    String lines(int first, int last) {
      boolean one = first == last;
      return switch (this) {
        case GITHUB -> one ? "L" + first : "L" + first + "-L" + last;
        case GITLAB -> one ? "L" + first : "L" + first + "-" + last;
        case BITBUCKET -> one ? "lines-" + first : "lines-" + first + ":" + last;
      };
    }
  }

  /** Where a remote's address says its repository is. */
  private record Address(String scheme, String host, int port, String path) {}

  private static final Pattern URL =
      Pattern.compile(
          "([A-Za-z][A-Za-z0-9+.-]*)://(?:[^@/]*@)?(\\[[^\\]]*\\]|[^/:@]+)(?::(\\d+))?(/.*)?");
  private static final Pattern SHORT = Pattern.compile("(?:[^@/:]+@)?([^/:@]+):(?!//)(.*)");
  private static final Set<String> PUBLIC =
      Set.of(
          "github.com",
          "www.github.com",
          "gitlab.com",
          "www.gitlab.com",
          "bitbucket.org",
          "www.bitbucket.org");
  private static final Pattern COMMIT = Pattern.compile("[0-9a-fA-F]{7,64}");

  private static Optional<Address> address(String remote) {
    var text = remote.strip();
    var url = URL.matcher(text);
    if (url.matches()) {
      var scheme = url.group(1).toLowerCase(Locale.ROOT);
      boolean web = scheme.equals("http") || scheme.equals("https");
      if (!web
          && !scheme.equals("ssh")
          && !scheme.equals("git")
          && !scheme.equals("git+ssh")
          && !scheme.equals("ssh+git")) {
        return Optional.empty();
      }
      int port = web && url.group(3) != null ? Integer.parseInt(url.group(3)) : -1;
      var path = url.group(4) == null ? "" : decode(url.group(4));
      return Optional.of(
          new Address(
              scheme.equals("http") ? "http" : "https",
              url.group(2).toLowerCase(Locale.ROOT),
              port,
              path));
    }
    var shortForm = SHORT.matcher(text);
    if (shortForm.matches() && !text.contains("\\") && !text.matches("[A-Za-z]:.*")) {
      return Optional.of(
          new Address(
              "https", shortForm.group(1).toLowerCase(Locale.ROOT), -1, shortForm.group(2)));
    }
    return Optional.empty();
  }

  /** The site whose pages {@code remote}'s host serves, if it is one of those this class knows. */
  public static Optional<Site> host(String remote) {
    return address(remote).flatMap(a -> site(a.host()));
  }

  private static Optional<Site> site(String host) {
    var h = host.startsWith("www.") ? host.substring(4) : host;
    var first = h.contains(".") ? h.substring(0, h.indexOf('.')) : h;
    if (h.equals("github.com") || first.equals("github") && h.contains(".")) {
      return Optional.of(Site.GITHUB);
    }
    if (h.equals("gitlab.com") || first.equals("gitlab") && h.contains(".")) {
      return Optional.of(Site.GITLAB);
    }
    if (h.equals("bitbucket.org")) {
      return Optional.of(Site.BITBUCKET);
    }
    return Optional.empty();
  }

  /**
   * The link to lines {@code first} to {@code last} (from 1, both included; equal for one line) of
   * {@code path} (relative to the repository's top, with {@code /}) at {@code commit} (a hex object
   * id), on the page of the repository {@code remote} names. Nothing when the host is not a known
   * one, the address has no {@code owner/repo} path, or the commit, path or lines are not what they
   * say.
   */
  public static Optional<String> of(
      String remote, String commit, String path, int first, int last) {
    if (!COMMIT.matcher(commit).matches()
        || path.isEmpty()
        || path.startsWith("/")
        || path.indexOf('\0') >= 0
        || first < 1
        || last < first) {
      return Optional.empty();
    }
    return page(remote)
        .map(p ->
            p.base()
                + "/"
                + p.site().view
                + "/"
                + commit.toLowerCase(Locale.ROOT)
                + "/"
                + encode(path)
                + "#"
                + p.site().lines(first, last));
  }

  /** A repository's page on its site: the address of the page, without a slash at its end. */
  private record Page(Site site, String base) {}

  /**
   * The page of the repository {@code remote} names, when its host is a known one and it names an
   * owner and a repo.
   */
  private static Optional<Page> page(String remote) {
    var found = address(remote);
    if (found.isEmpty()) {
      return Optional.empty();
    }
    var a = found.get();
    var site = site(a.host());
    var repository = a.path().replaceAll("^/+|/+$", "");
    if (repository.endsWith(".git")) {
      repository = repository.substring(0, repository.length() - ".git".length());
    }
    if (site.isEmpty()
        || repository.split("/", -1).length < 2
        || repository.contains("//")
        || repository.startsWith("/")) {
      return Optional.empty();
    }
    boolean plain = a.scheme().equals("http") && !PUBLIC.contains(a.host());
    var base = (plain ? "http" : "https") + "://" + a.host() + (a.port() > 0 ? ":" + a.port() : "");
    return Optional.of(new Page(site.get(), base + "/" + encode(repository)));
  }

  /**
   * The page that starts a pull request (a merge request on GitLab) from {@code branch}, pushed to
   * the repository {@code remote} names, into the repository's default branch; the site asks for
   * the title and the rest. Nothing when the host is not a known one, the address names no
   * repository, or the branch is not a branch's name.
   *
   * <ul>
   *   <li>GitHub: {@code https://host/owner/repo/compare/BRANCH?expand=1}
   *   <li>GitLab: {@code
   *       https://host/group/project/-/merge_requests/new?merge_request%5Bsource_branch%5D=BRANCH}
   *   <li>Bitbucket Cloud: {@code
   *       https://bitbucket.org/workspace/repo/pull-requests/new?source=BRANCH}
   * </ul>
   */
  public static Optional<String> pullRequest(String remote, String branch) {
    if (branch.isBlank()
        || branch.startsWith("-")
        || branch.startsWith("/")
        || branch.endsWith("/")
        || branch.contains("..")
        || branch.chars().anyMatch(c -> c <= 0x20 || c == 0x7f)) {
      return Optional.empty();
    }
    return page(remote)
        .map(p ->
            switch (p.site()) {
              case GITHUB -> p.base() + "/compare/" + encode(branch) + "?expand=1";
              case GITLAB ->
                  p.base()
                      + "/-/merge_requests/new?merge_request%5Bsource_branch%5D="
                      + encode(branch).replace("/", "%2F");
              case BITBUCKET ->
                  p.base() + "/pull-requests/new?source=" + encode(branch).replace("/", "%2F");
            });
  }

  /**
   * {@code path} with every byte that is not unreserved written as {@code %XX}, the slashes between
   * segments kept.
   */
  static String encode(String path) {
    var out = new StringBuilder();
    for (byte b : path.getBytes(StandardCharsets.UTF_8)) {
      char c = (char) (b & 0xff);
      boolean plain =
          c >= 'A' && c <= 'Z'
              || c >= 'a' && c <= 'z'
              || c >= '0' && c <= '9'
              || c == '-'
              || c == '.'
              || c == '_'
              || c == '~'
              || c == '/';
      if (plain) {
        out.append(c);
      } else {
        out.append('%')
            .append(Character.toUpperCase(Character.forDigit(c >> 4, 16)))
            .append(Character.toUpperCase(Character.forDigit(c & 15, 16)));
      }
    }
    return out.toString();
  }

  /**
   * {@code text} with its valid {@code %XX} escapes read as UTF-8 bytes; others stay as written.
   */
  private static String decode(String text) {
    var bytes = new ByteArrayOutputStream();
    for (int i = 0; i < text.length(); i++) {
      char c = text.charAt(i);
      if (c == '%'
          && i + 2 < text.length()
          && Character.digit(text.charAt(i + 1), 16) >= 0
          && Character.digit(text.charAt(i + 2), 16) >= 0) {
        bytes.write(
            Character.digit(text.charAt(i + 1), 16) << 4 | Character.digit(text.charAt(i + 2), 16));
        i += 2;
      } else {
        var b = String.valueOf(c).getBytes(StandardCharsets.UTF_8);
        if (Character.isHighSurrogate(c) && i + 1 < text.length()) {
          b = text.substring(i, i + 2).getBytes(StandardCharsets.UTF_8);
          i++;
        }
        bytes.writeBytes(b);
      }
    }
    return bytes.toString(StandardCharsets.UTF_8);
  }
}
