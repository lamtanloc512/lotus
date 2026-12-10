package lotus.parity;

import io.quarkus.test.junit.QuarkusTest;

/** {@link ParityTest} in Light Modern: the system is light for both apps. */
@QuarkusTest
class LightParityTest extends ParityTest {

  @Override
  String look() {
    return "light";
  }
}
