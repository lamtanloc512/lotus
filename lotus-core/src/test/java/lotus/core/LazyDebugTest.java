package lotus.core;

import java.util.ArrayList;
import java.util.Collections;
import net.jqwik.api.Example;

class LazyDebugTest {
  @Example
  void debug() {
    var heights = new ArrayList<Float>(Collections.nCopies(60, 10f));
    var rows = new ArrayList<LazyLayoutLawsTest.Row>();
    for (int i = 0; i < heights.size(); i++) rows.add(new LazyLayoutLawsTest.Row(i, heights.get(i)));
    var app = LazyLayoutLawsTest.app(rows, true);
    System.out.println("BEFORE " + app.interaction().scroll());
    app.send("row-21");
    System.out.println("SENT " + app.interaction().scroll());
    app.settle();
    System.out.println("SETTLED " + app.interaction().scroll());
    app.idle();
    System.out.println("IDLE " + app.interaction().scroll());
    System.out.println(app.dump().lines().filter(l -> l.contains("row 2")).toList());
  }
}
