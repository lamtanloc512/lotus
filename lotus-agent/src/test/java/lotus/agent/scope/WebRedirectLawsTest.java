package lotus.agent.scope;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.URI;
import java.util.Locale;
import net.jqwik.api.Arbitraries;
import net.jqwik.api.Arbitrary;
import net.jqwik.api.Example;
import net.jqwik.api.ForAll;
import net.jqwik.api.Property;
import net.jqwik.api.Provide;

/** The laws of {@link WebPages#redirect}: a hop never leaves the approved origin unseen. */
class WebRedirectLawsTest {

  private static final URI APPROVED = URI.create("http://docs.example/start");

  @Provide
  Arbitrary<String> hosts() {
    return Arbitraries.strings()
        .withCharRange('a', 'z')
        .ofMinLength(1)
        .ofMaxLength(8)
        .map(h -> h + ".test");
  }

  @Property
  void aRedirectToAnotherHostNeverFollows(@ForAll("hosts") String host, @ForAll boolean https) {
    var other = (https ? "https://" : "http://") + host + "/x";
    var hop = WebPages.redirect(APPROVED, APPROVED, 302, other, h -> false);
    assertThat(hop).isInstanceOf(WebPages.Hop.End.class);
    assertThat(((WebPages.Hop.End) hop).result())
        .contains("its own web_fetch call")
        .doesNotStartWith("Error:");
  }

  @Property
  void theSameHostInAnyCaseFollows(
      @ForAll("hosts") String host, @ForAll boolean upper, @ForAll boolean https) {
    var approved = URI.create("http://" + host + "/a");
    var named = upper ? host.toUpperCase(Locale.ROOT) : host;
    var target = (https ? "https://" : "http://") + named + "/b?q=1#f";
    var hop = WebPages.redirect(approved, approved, 301, target, h -> false);
    assertThat(hop).isInstanceOf(WebPages.Hop.Follow.class);
    assertThat(((WebPages.Hop.Follow) hop).uri().getPath()).isEqualTo("/b");
  }

  @Property
  void aRelativeLocationStaysOnTheHost(@ForAll("hosts") String host) {
    var approved = URI.create("https://" + host + ":8443/a/b");
    var hop = WebPages.redirect(approved, approved, 302, "../c", h -> false);
    assertThat(hop).isEqualTo(new WebPages.Hop.Follow(URI.create("https://" + host + ":8443/c")));
  }

  @Property
  void aRedirectNeverGoesDownFromHttps(@ForAll("hosts") String host) {
    var approved = URI.create("https://" + host + "/a");
    var hop = WebPages.redirect(approved, approved, 302, "http://" + host + "/a", h -> false);
    assertThat(hop).isInstanceOf(WebPages.Hop.End.class);
    assertThat(((WebPages.Hop.End) hop).result())
        .startsWith("Error: ")
        .contains("https down to http");
  }

  @Property
  void aPublicHostNeverLeadsToAPrivateOne(@ForAll("hosts") String host) {
    var approved = URI.create("http://" + host + "/a");
    var hop = WebPages.redirect(approved, approved, 302, "http://" + host + "/b", h -> true);
    assertThat(hop).isInstanceOf(WebPages.Hop.Follow.class);
    var toPrivate =
        WebPages.redirect(
            approved, approved, 302, "http://internal.test/b", h -> h.equals("internal.test"));
    assertThat(((WebPages.Hop.End) toPrivate).result())
        .startsWith("Error: ")
        .contains("local or private");
  }

  @Example
  void anApprovedPrivateHostMayRedirectWithinItself() {
    var approved = URI.create("http://localhost:3000/a");
    assertThat(WebPages.redirect(approved, approved, 302, "/b", h -> true))
        .isInstanceOf(WebPages.Hop.Follow.class);
  }

  @Example
  void theUpgradeToHttpsMapsDefaultPortsAndNothingElse() {
    var approved = URI.create("http://h.test/a");
    assertThat(WebPages.sameOrigin(approved, URI.create("https://h.test/a"))).isTrue();
    assertThat(WebPages.sameOrigin(approved, URI.create("https://h.test:444/a"))).isFalse();
    assertThat(WebPages.sameOrigin(approved, URI.create("http://h.test:81/a"))).isFalse();
    assertThat(WebPages.sameOrigin(URI.create("https://h.test/a"), URI.create("http://h.test/a")))
        .isFalse();
    assertThat(
            WebPages.sameOrigin(
                URI.create("http://h.test:8080/"), URI.create("https://h.test:8080/")))
        .isTrue();
  }

  @Example
  void userInfoAndOtherSchemesAreRefused() {
    assertThat(
            ((WebPages.Hop.End)
                    WebPages.redirect(
                        APPROVED, APPROVED, 302, "http://u:p@docs.example/", h -> false))
                .result())
        .startsWith("Error: ")
        .doesNotContain("u:p");
    assertThat(
            ((WebPages.Hop.End)
                    WebPages.redirect(APPROVED, APPROVED, 302, "ftp://docs.example/", h -> false))
                .result())
        .startsWith("Error: ");
    assertThat(
            ((WebPages.Hop.End)
                    WebPages.redirect(APPROVED, APPROVED, 302, "http://bad host/", h -> false))
                .result())
        .startsWith("Error: ");
    assertThat(
            ((WebPages.Hop.End) WebPages.redirect(APPROVED, APPROVED, 302, " ", h -> false))
                .result())
        .startsWith("Error: ");
  }

  @Example
  void localAndPrivateAddressesAreTheOnesThatAreRefused() throws Exception {
    for (var local :
        new String[] {
          "127.0.0.1",
          "::1",
          "169.254.169.254",
          "10.1.2.3",
          "172.16.0.1",
          "192.168.1.1",
          "0.0.0.0",
          "fd00::1",
          "fe80::1",
          "::ffff:127.0.0.1"
        }) {
      assertThat(WebPages.isPrivate(InetAddress.getByName(local))).as(local).isTrue();
    }
    for (var open : new String[] {"8.8.8.8", "93.184.216.34", "2606:4700:4700::1111"}) {
      assertThat(WebPages.isPrivate(InetAddress.getByName(open))).as(open).isFalse();
    }
  }
}
