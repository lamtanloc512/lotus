package lotus.parity;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.QuarkusTestProfile;
import io.quarkus.test.junit.TestProfile;
import java.util.Map;

/** {@link ParityTest} in Dark Modern: the system is dark for both apps. */
@QuarkusTest
@TestProfile(DarkParityTest.Dark.class)
class DarkParityTest extends ParityTest {

  @Override
  String look() {
    return "dark";
  }

  /** Studio started as on a dark system. */
  public static final class Dark implements QuarkusTestProfile {

    @Override
    public Map<String, String> getConfigOverrides() {
      return Map.of("lotus.studio.dark", "true");
    }
  }
}
