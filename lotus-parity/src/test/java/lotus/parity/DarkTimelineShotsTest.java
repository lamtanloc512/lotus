package lotus.parity;

import io.quarkus.test.junit.QuarkusTest;
import io.quarkus.test.junit.TestProfile;

/** {@link TimelineShotsTest} in Dark Modern: the system is dark for both apps. */
@QuarkusTest
@TestProfile(DarkParityTest.Dark.class)
class DarkTimelineShotsTest extends TimelineShotsTest {

  @Override
  String look() {
    return "dark";
  }
}
