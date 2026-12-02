import java.util.Arrays;
import xime.ui.menu.BlurPopupMenu;

/** java -ea -cp <XIME.UI classes>:<android.jar> PopupPlaceTest.java */
public class PopupPlaceTest {
    public static void main(String[] args) {
        // below the anchor, right edges aligned
        check(new int[]{900, 600}, BlurPopupMenu.place(1000, 500, 100, 100, 200, 300, 0, 0, 1200, 2000, 10));
        // no room below: above
        check(new int[]{900, 1500}, BlurPopupMenu.place(1000, 1800, 100, 100, 200, 300, 0, 0, 1200, 2000, 10));
        // anchor near the left edge: pushed inside
        check(new int[]{10, 600}, BlurPopupMenu.place(0, 500, 100, 100, 200, 300, 0, 0, 1200, 2000, 10));
        // a whole list as anchor: centered
        check(new int[]{500, 850}, BlurPopupMenu.place(0, 200, 1200, 1600, 200, 300, 0, 0, 1200, 2000, 10));
        System.out.println("popup placement ok");
    }

    private static void check(int[] expected, int[] actual) {
        if (!Arrays.equals(expected, actual)) {
            throw new AssertionError(Arrays.toString(expected) + " != " + Arrays.toString(actual));
        }
    }
}
