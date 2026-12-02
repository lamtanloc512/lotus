package lotus.agent.scope;

import java.net.ConnectException;
import java.net.Inet6Address;
import java.net.InetAddress;
import java.net.URI;
import java.net.URISyntaxException;
import java.net.UnknownHostException;
import java.net.http.HttpTimeoutException;
import java.nio.channels.UnresolvedAddressException;
import java.nio.charset.Charset;
import java.nio.charset.IllegalCharsetNameException;
import java.nio.charset.StandardCharsets;
import java.nio.charset.UnsupportedCharsetException;
import java.security.cert.CertificateException;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Predicate;
import java.util.regex.Pattern;
import javax.net.ssl.SSLException;

/**
 * What {@code web_fetch} decides without touching the network: which addresses it accepts, which content types it
 * returns, how a body becomes text, how the result reads, and how a failure is put in one line. Pure (FP core):
 * every method is a function of its arguments.
 */
final class WebPages {

    /** The characters returned when {@code max_chars} is not given. */
    static final int DEFAULT_CHARS = 20_000;
    /** The most characters one call may ask for. */
    static final int MAX_CHARS = 100_000;
    /** The most characters of an error page shown with its status. */
    static final int ERROR_SNIPPET = 500;

    private static final Pattern BLANKS = Pattern.compile("\\s+");

    private WebPages() {
    }

    /** An address the tool may request, or why it may not. */
    sealed interface Target permits Target.Allowed, Target.Refused {

        /**
         * An http or https address with a host and no user name or password.
         *
         * @param uri the address
         */
        record Allowed(URI uri) implements Target {
            public Allowed {
                Objects.requireNonNull(uri, "uri");
            }
        }

        /**
         * An address the tool does not fetch.
         *
         * @param error the result to give the model, starting with {@code Error:}
         */
        record Refused(String error) implements Target {
            public Refused {
                Objects.requireNonNull(error, "error");
            }
        }
    }

    /**
     * Reads the model's {@code url} argument.
     *
     * @param text what the model gave; may be null or not a URL at all
     * @return the address, or the error result that says why not
     */
    static Target target(String text) {
        if (text == null || text.isBlank()) {
            return new Target.Refused("Error: url is empty; give an http or https address");
        }
        var trimmed = text.strip();
        URI uri;
        try {
            uri = new URI(trimmed);
        } catch (URISyntaxException e) {
            return new Target.Refused("Error: not a URL: " + shorten(trimmed, 200) + " (" + e.getReason() + ")");
        }
        var scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) {
            return new Target.Refused("Error: only http and https URLs can be fetched, not "
                    + shorten(trimmed, 200));
        }
        if (uri.getHost() == null || uri.getHost().isEmpty()) {
            return new Target.Refused("Error: the URL has no host: " + shorten(trimmed, 200));
        }
        if (uri.getUserInfo() != null) {
            return new Target.Refused("Error: the URL carries a user name or password, which web_fetch never sends");
        }
        return new Target.Allowed(uri);
    }

    /** The number of characters to return for the model's {@code max_chars}: the default, or the value kept in range. */
    static int limit(Integer maxChars) {
        return maxChars == null ? DEFAULT_CHARS : Math.clamp(maxChars, 1, MAX_CHARS);
    }

    /** The media type of a Content-Type value, lower case, without its parameters. */
    static String mediaType(String contentType) {
        var value = contentType == null ? "" : contentType;
        int semi = value.indexOf(';');
        return (semi < 0 ? value : value.substring(0, semi)).strip().toLowerCase(Locale.ROOT);
    }

    /** Whether the tool returns this content type: text, JSON, XML and the {@code +json} and {@code +xml} types. */
    static boolean isText(String contentType) {
        var type = mediaType(contentType);
        return type.startsWith("text/") || type.equals("application/json") || type.equals("application/xml")
                || type.endsWith("+json") || type.endsWith("+xml");
    }

    /** Whether the content type is a page to turn into readable text. */
    static boolean isHtml(String contentType) {
        var type = mediaType(contentType);
        return type.equals("text/html") || type.equals("application/xhtml+xml");
    }

    /** The charset a Content-Type value names; UTF-8 when it names none or one this JDK lacks. */
    static Charset charset(String contentType) {
        var value = contentType == null ? "" : contentType;
        for (var part : value.split(";")) {
            var p = part.strip();
            if (p.regionMatches(true, 0, "charset=", 0, 8)) {
                var name = p.substring(8).strip().replace("\"", "").replace("'", "");
                try {
                    return Charset.forName(name);
                } catch (IllegalCharsetNameException | UnsupportedCharsetException e) {
                    return StandardCharsets.UTF_8;
                }
            }
        }
        return StandardCharsets.UTF_8;
    }

    /**
     * The text of a body: decoded with the content type's charset; a page of HTML becomes readable text, anything
     * else stays as it is. A body cut in the middle of a character loses that half character.
     *
     * @param contentType the response's Content-Type value
     * @param body        the bytes read
     * @param cut         whether the body was cut short
     */
    static String textOf(String contentType, byte[] body, boolean cut) {
        var text = new String(body, charset(contentType));
        if (cut && text.endsWith("\uFFFD")) {
            text = text.substring(0, text.length() - 1);
        }
        return isHtml(contentType) ? HtmlText.toText(text) : text;
    }

    /**
     * The result of a successful fetch: a header, a blank line, then the text cut at {@code limit} characters; a
     * last line says when it was cut and how long the whole text was.
     *
     * @param url         the address after redirects
     * @param status      the response status
     * @param contentType the Content-Type value, or empty
     * @param text        the text of the body
     * @param bodyCut     whether the body was longer than the tool reads
     * @param limit       the most text characters to return
     * @param bodyLimit   the most body bytes the tool reads, for the note
     */
    static String page(URI url, int status, String contentType, String text, boolean bodyCut, int limit,
                       int bodyLimit) {
        var out = new StringBuilder();
        out.append("URL: ").append(url).append("\nStatus: ").append(status).append("\nContent-Type: ")
                .append(contentType.isEmpty() ? "(none)" : contentType).append("\n\n");
        int shown = Math.min(text.length(), limit);
        if (shown < text.length() && Character.isHighSurrogate(text.charAt(shown - 1))) {
            shown--;
        }
        out.append(text.isEmpty() ? "(no text)" : text.substring(0, shown));
        var more = shown == text.length() ? "" : "the first " + shown + " of " + (bodyCut ? "at least " : "")
                + text.length() + " characters are shown"
                + (limit < MAX_CHARS ? "; pass max_chars (up to " + MAX_CHARS + ") for more" : "");
        var big = bodyCut ? "the page is larger than " + megabytes(bodyLimit) + " and only its first "
                + megabytes(bodyLimit) + " were read" : "";
        if (!more.isEmpty() || !big.isEmpty()) {
            var note = more.isEmpty() ? big + "; its text is " + text.length() + " characters"
                    : big.isEmpty() ? more : more + "; " + big;
            out.append("\n[Cut: ").append(note).append("]");
        }
        return out.toString();
    }

    private static String megabytes(int bytes) {
        return bytes % (1024 * 1024) == 0 ? bytes / (1024 * 1024) + " MB" : bytes / 1024 + " KB";
    }

    /**
     * The result for a status of 400 or more: the status, then the start of the body's text if there is one.
     *
     * @param url     the address after redirects
     * @param status  the response status
     * @param snippet the start of the body's text, or empty
     */
    static String httpError(URI url, int status, String snippet) {
        var text = snippet.strip();
        return "Error: HTTP " + status + " from " + url + (text.isEmpty() ? "" : "\n" + shorten(text, ERROR_SNIPPET));
    }

    /**
     * The result for a redirect the client did not follow, which is one from https down to http.
     *
     * @param url      the address that answered
     * @param status   the 3xx status
     * @param location the Location header, or empty
     */
    static String unfollowed(URI url, int status, String location) {
        if (location.isEmpty()) {
            return "Error: HTTP " + status + " from " + url + " with nothing to read";
        }
        boolean down = "https".equalsIgnoreCase(url.getScheme()) && location.regionMatches(true, 0, "http:", 0, 5);
        return "Error: HTTP " + status + " from " + url + " redirects to " + shorten(location, 300)
                + (down ? ", which is not followed: web_fetch never goes from https down to http" : ", which was not followed");
    }

    /** The most redirects one fetch follows. */
    static final int MAX_REDIRECTS = 5;

    /** What to do with a 301, 302, 303, 307 or 308 answer. */
    sealed interface Hop permits Hop.Follow, Hop.End {

        /**
         * A target the tool may request next.
         *
         * @param uri the absolute address
         */
        record Follow(URI uri) implements Hop {
            public Follow {
                Objects.requireNonNull(uri, "uri");
            }
        }

        /**
         * A target the tool does not request: the fetch ends with this result.
         *
         * @param result the text for the model; starts with {@code Error:} when the redirect was refused, and
         *               is plain information when the target is another host the user can approve itself
         */
        record End(String result) implements Hop {
            public End {
                Objects.requireNonNull(result, "result");
            }
        }
    }

    /** Whether a status is a redirect that the tool follows, as a GET. */
    static boolean isRedirect(int status) {
        return status == 301 || status == 302 || status == 303 || status == 307 || status == 308;
    }

    /**
     * Decides one redirect hop. The checks, in order: the {@code Location} resolves to an http or https address
     * with a host; it is not from https down to http; it has no user name or password; its host does not resolve
     * to a loopback, link-local, private or any-local address unless the approved URL's host did too; it is the
     * approved URL's own origin (same host name and port, compared without case, or the http to https upgrade
     * of it), otherwise the fetch ends and the model is told to fetch that address with its own call.
     *
     * @param approved    the address the user approved
     * @param from        the address that answered with the redirect
     * @param status      the 3xx status
     * @param location    the Location header
     * @param privateHost whether a host name resolves to a non-public address; the only impure input
     */
    static Hop redirect(URI approved, URI from, int status, String location, Predicate<String> privateHost) {
        var origin = "HTTP " + status + " from " + from;
        if (location.isBlank()) {
            return new Hop.End(unfollowed(from, status, ""));
        }
        URI target;
        try {
            target = from.resolve(new URI(location.strip()));
        } catch (URISyntaxException | IllegalArgumentException e) {
            return new Hop.End("Error: " + origin + " redirects to a Location that is not a URL: "
                    + shorten(location, 200));
        }
        var scheme = target.getScheme() == null ? "" : target.getScheme().toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) {
            return new Hop.End("Error: " + origin + " redirects to " + shorten(target.toString(), 300)
                    + ", which is not fetched: only http and https URLs can be fetched");
        }
        if (target.getHost() == null || target.getHost().isEmpty()) {
            return new Hop.End("Error: " + origin + " redirects to an address with no host: "
                    + shorten(target.toString(), 300));
        }
        if ("https".equalsIgnoreCase(from.getScheme()) && scheme.equals("http")) {
            return new Hop.End(unfollowed(from, status, target.toString()));
        }
        if (target.getUserInfo() != null) {
            return new Hop.End("Error: " + origin
                    + " redirects to a URL that carries a user name or password, which web_fetch never sends");
        }
        if (privateHost.test(target.getHost()) && !privateHost.test(approved.getHost())) {
            return new Hop.End("Error: " + origin + " redirects to " + shorten(target.toString(), 300)
                    + ", which is a local or private network address; a public page cannot lead web_fetch there");
        }
        if (!sameOrigin(approved, target)) {
            return new Hop.End(origin + " redirects to " + shorten(target.toString(), 300)
                    + ", another address than the one that was approved, so web_fetch did not follow it."
                    + " To read it, fetch it with its own web_fetch call, which is shown to the user for approval.");
        }
        return new Hop.Follow(target);
    }

    /** Whether {@code target} is {@code approved}'s host and port, or the http to https upgrade of them. */
    static boolean sameOrigin(URI approved, URI target) {
        if (approved.getHost() == null || target.getHost() == null
                || !approved.getHost().equalsIgnoreCase(target.getHost())) {
            return false;
        }
        int was = effectivePort(approved);
        int now = effectivePort(target);
        boolean sameScheme = approved.getScheme().equalsIgnoreCase(target.getScheme());
        boolean upgrade = "http".equalsIgnoreCase(approved.getScheme()) && "https".equalsIgnoreCase(target.getScheme())
                && (was == 80 ? now == 443 : now == was);
        return sameScheme ? was == now : upgrade;
    }

    private static int effectivePort(URI uri) {
        return uri.getPort() >= 0 ? uri.getPort() : "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }

    /** Whether an address is loopback, link-local, site-local, any-local, or in IPv6's unique local range fc00::/7. */
    static boolean isPrivate(InetAddress address) {
        return address.isLoopbackAddress() || address.isLinkLocalAddress() || address.isSiteLocalAddress()
                || address.isAnyLocalAddress()
                || address instanceof Inet6Address v6 && (v6.getAddress()[0] & 0xFE) == 0xFC;
    }

    /**
     * The result for a content type the tool does not return.
     *
     * @param contentType the Content-Type value, or empty
     * @param size        the Content-Length, or -1 when unknown
     */
    static String refused(String contentType, long size) {
        var type = contentType.isEmpty() ? "no content type" : mediaType(contentType);
        return "Error: web_fetch only returns text, JSON and XML; this is " + type
                + (size >= 0 ? " (" + size + " bytes)" : " (size unknown)");
    }

    /**
     * One line saying why a request failed, for the model: no stack trace, no class names for the usual causes.
     *
     * @param failure the exception the HTTP client threw
     * @param url     the address asked for
     */
    static String describe(Throwable failure, URI url) {
        var host = url.getHost();
        if (causedBy(failure, HttpTimeoutException.class) != null) {
            return "timed out talking to " + host;
        }
        var certificate = causedBy(failure, CertificateException.class);
        if (certificate != null) {
            return "the certificate of " + host + " was rejected: " + oneLine(certificate.getMessage());
        }
        var tls = causedBy(failure, SSLException.class);
        if (tls != null) {
            return "the secure connection to " + host + " failed: " + oneLine(tls.getMessage());
        }
        if (causedBy(failure, UnknownHostException.class) != null
                || causedBy(failure, UnresolvedAddressException.class) != null) {
            return "unknown host " + host;
        }
        var connect = causedBy(failure, ConnectException.class);
        if (connect != null) {
            return "could not connect to " + host + (url.getPort() < 0 ? "" : ":" + url.getPort()) + ": "
                    + oneLine(connect.getMessage());
        }
        var type = failure.getClass().getSimpleName();
        return failure.getMessage() == null ? type : type + ": " + oneLine(failure.getMessage());
    }

    /** The first throwable of {@code type} in {@code failure}'s chain of causes, or null. */
    private static Throwable causedBy(Throwable failure, Class<? extends Throwable> type) {
        for (Throwable t = failure; t != null; t = t.getCause()) {
            if (type.isInstance(t)) {
                return t;
            }
        }
        return null;
    }

    private static String oneLine(String s) {
        return s == null ? "no detail" : shorten(BLANKS.matcher(s).replaceAll(" ").strip(), 200);
    }

    /** {@code s} cut to {@code max} characters, with an ellipsis when something was cut. */
    static String shorten(String s, int max) {
        return s.length() <= max ? s : s.substring(0, Character.isHighSurrogate(s.charAt(max - 1)) ? max - 1 : max) + "…";
    }
}
