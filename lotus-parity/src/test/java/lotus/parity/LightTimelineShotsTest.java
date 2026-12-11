package lotus.parity;

import io.quarkus.test.junit.QuarkusTest;

/** {@link TimelineShotsTest} in Light Modern. */
@QuarkusTest
class LightTimelineShotsTest extends TimelineShotsTest {

  @Override
  String look() {
    return "light";
  }
}
