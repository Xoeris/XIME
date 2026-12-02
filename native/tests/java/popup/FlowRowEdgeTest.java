import xime.ui.layout.FlowRow;

/** java -ea -cp <XIME.UI classes>:<android.jar> FlowRowEdgeTest.java */
public class FlowRowEdgeTest {
    public static void main(String[] args) {
        check(0, FlowRow.beyondEnd(50, 10, 100));    // inside
        check(-5, FlowRow.beyondEnd(5, -10, 100));   // past the start
        check(7, FlowRow.beyondEnd(95, 12, 100));    // past the end
        check(8, FlowRow.beyondEnd(0, 8, 0));        // nothing to scroll
        System.out.println("row edge ok");
    }

    private static void check(int expected, int actual) {
        if (expected != actual) throw new AssertionError(expected + " != " + actual);
    }
}
