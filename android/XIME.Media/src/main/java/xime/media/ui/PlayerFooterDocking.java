package xime.media.ui;

import android.view.View;
import android.view.ViewGroup;
import xime.ui.menu.FooterMenu;

/** Pixel geometry for docking the very-compact player beside a floating footer. */
public final class PlayerFooterDocking {
    private PlayerFooterDocking() {}

    /** Find a scene's actual footer independently of its app-specific resource ID. */
    public static FooterMenu findFooter(View root) {
        if (root == null || root.getVisibility() != View.VISIBLE) return null;
        if (root instanceof FooterMenu) return (FooterMenu) root;
        if (root instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) root;
            for (int i = 0; i < group.getChildCount(); i++) {
                FooterMenu footer = findFooter(group.getChildAt(i));
                if (footer != null) return footer;
            }
        }
        return null;
    }

    public static int footerLeadingMargin(int baseMargin, int squareSize, int gap) {
        return baseMargin + squareSize + gap;
    }

    public static int playerBottomMargin(int parentHeight, int footerCenterY,
                                         int squareSize, int extraOffset) {
        return Math.max(0, parentHeight - footerCenterY - squareSize / 2 + extraOffset);
    }
}
