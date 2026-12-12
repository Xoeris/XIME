package xime.tools.files;

import android.app.AlertDialog;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.TextView;
import android.widget.Toast;

import androidx.appcompat.app.AppCompatActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowCompat;
import androidx.core.view.WindowInsetsCompat;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import xime.animation.CardMorpher;
import xime.tools.R;
import xime.ui.dialog.BlurPopup;
import xime.ui.menu.FooterActionBar;
import xime.ui.menu.FooterMenu;
import xime.ui.menu.HeaderMenu;
import xime.ui.menu.MainNavigation;

/** The frame the file screens share: XIME header, content, floating footer, and background work. */
abstract class FileScreen extends AppCompatActivity
        implements xime.media.ui.PlayerActivityLifecycleCallbacks.PlayerHost {
    /** The mini player stays beside the footer, as on the home screen, so nothing jumps between screens. */
    @Override
    public boolean isMediaPlayerVisible() {
        return true;
    }

    File file;
    HeaderMenu header;
    FooterMenu footer;
    private boolean ownFooter;
    private boolean hasOptions;
    FrameLayout content;
    final Handler main = new Handler(Looper.getMainLooper());
    final ExecutorService worker = Executors.newSingleThreadExecutor();

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        String path = getIntent().getStringExtra(XimeFiles.EXTRA_FILE_PATH);
        if (path == null) {
            finish();
            return;
        }
        file = new File(path);
        WindowCompat.setDecorFitsSystemWindows(getWindow(), false);
        if (getSupportActionBar() != null) getSupportActionBar().hide();
        CardMorpher.prepareEnter(this);
        setContentView(R.layout.xime_file_screen);
        if (CardMorpher.isActive(this)) {
            // Posted, so that the subclass has filled the screen before the card grows into it.
            View screen = findViewById(android.R.id.content);
            screen.post(() -> CardMorpher.startEnter(this, screen));
        }
        header = findViewById(R.id.xime_file_header);
        android.widget.LinearLayout stack = findViewById(R.id.xime_file_stack);
        footer = MainNavigation.create(this);
        // An app that declares no main navigation gets the screen's options as its only footer.
        ownFooter = footer == null;
        if (ownFooter) {
            footer = new FooterMenu(this);
            footer.setVisibility(View.GONE);
        }
        float scale = getResources().getDisplayMetrics().density;
        android.widget.LinearLayout.LayoutParams footerParams =
                new android.widget.LinearLayout.LayoutParams(-1, Math.round(64 * scale));
        footerParams.leftMargin = footerParams.rightMargin = Math.round(16 * scale);
        stack.addView(footer, footerParams);
        content = findViewById(R.id.xime_file_content);
        header.setTitle(file.getName());
        header.setFixedCollapsed(true);
        header.setBlurRootView(content);
        footer.setBlurRootView(content);
        findViewById(R.id.xime_file_back).setOnClickListener(v -> getOnBackPressedDispatcher().onBackPressed());
        View root = findViewById(R.id.xime_file_root);
        ViewCompat.setOnApplyWindowInsetsListener(root, (v, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            root.setPadding(bars.left, 0, bars.right, 0);
            // Content sits between the header and the footer; both float over the edges.
            float density = getResources().getDisplayMetrics().density;
            content.setPadding(0, header.getCollapsedHeight() + Math.round(12 * density), 0,
                    bars.bottom + Math.round(footerRoom() * density));
            return insets;
        });
    }

    /** Space in dp the footers cover; a hidden main footer (second tablet pane) takes none. */
    private int footerRoom() {
        if (!ownFooter && footer.getVisibility() != View.VISIBLE) return hasOptions ? 96 : 16;
        return hasOptions && !ownFooter ? 168 : 96;
    }

    @Override
    protected void onDestroy() {
        closeWorker();
        CardMorpher.release(this);
        super.onDestroy();
    }

    /** Shrinks back into the card the screen came from. */
    @Override
    public void finishAfterTransition() {
        if (!CardMorpher.finish(this)) super.finishAfterTransition();
    }

    void closeWorker() {
        worker.shutdownNow();
    }

    /** The footer's options; a tap never leaves one highlighted. */
    void setFooter(int menu, java.util.function.IntConsumer onItem) {
        FooterMenu.OnItemSelectedListener listener = item -> {
            onItem.accept(item.getItemId());
            return false;
        };
        hasOptions = true;
        ViewCompat.requestApplyInsets(content);
        if (!ownFooter) {
            // Posted: the bar attaches to the footer's parent, which must be on screen first.
            footer.post(() -> new FooterActionBar(footer).show(this, menu, listener));
            return;
        }
        footer.setSelectedItemId(View.NO_ID - 1);
        footer.setMenu(menu);
        footer.setOnItemSelectedListener(listener);
        footer.setVisibility(View.VISIBLE);
    }

    interface Work<T> {
        T run(ArchiveEngine.Progress progress) throws Exception;
    }

    interface Done<T> {
        void accept(T value);
    }

    interface Failed {
        void accept(Exception error);
    }

    /** Runs work off the main thread behind a "please wait" popup that can cancel it. */
    <T> void runBusy(String title, Work<T> work, Done<T> done, Failed failed) {
        TextView status = new TextView(this);
        int padding = Math.round(24 * getResources().getDisplayMetrics().density);
        status.setPadding(padding, padding / 2, padding, 0);
        status.setSingleLine(true);
        status.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        status.setText("Please wait…");
        Future<?>[] task = new Future<?>[1];
        AlertDialog dialog = new AlertDialog.Builder(this).setTitle(title).setView(status).setCancelable(false)
                .setNegativeButton(android.R.string.cancel, (d, w) -> task[0].cancel(true)).create();
        BlurPopup.show(dialog);
        long[] shown = {0};
        task[0] = worker.submit(() -> {
            try {
                T value = work.run(name -> {
                    long now = System.currentTimeMillis();
                    if (now - shown[0] < 80) return;
                    shown[0] = now;
                    main.post(() -> status.setText(name));
                });
                main.post(() -> {
                    if (isDestroyed()) return;
                    dialog.dismiss();
                    done.accept(value);
                });
            } catch (Exception e) {
                main.post(() -> {
                    if (isDestroyed()) return;
                    dialog.dismiss();
                    failed.accept(e);
                });
            }
        });
    }

    void showError(Exception e) {
        String message = e.getMessage() != null ? e.getMessage() : e.getClass().getSimpleName();
        Toast.makeText(this, message, Toast.LENGTH_LONG).show();
    }

    void showText(String title, String message) {
        BlurPopup.show(new AlertDialog.Builder(this).setTitle(title).setMessage(message)
                .setPositiveButton(android.R.string.ok, null).create());
    }

    /** Fills the content area with a scrolling view that stretches past its ends, like every list in the apps. */
    void addBouncing(View scroller) {
        xime.ui.layout.ReflectLayout reflect = new xime.ui.layout.ReflectLayout(this);
        reflect.addView(scroller, new FrameLayout.LayoutParams(-1, -1));
        content.addView(reflect, new FrameLayout.LayoutParams(-1, -1));
    }

    /** A scrolling, selectable block of text filling the content area. */
    TextView addTextView() {
        androidx.core.widget.NestedScrollView scroll = new androidx.core.widget.NestedScrollView(this);
        TextView text = new TextView(this);
        int padding = Math.round(20 * getResources().getDisplayMetrics().density);
        text.setPadding(padding, 0, padding, padding);
        text.setTextSize(15);
        text.setTextColor(0xFFF0F0F5);
        text.setTextIsSelectable(true);
        scroll.addView(text, new ViewGroup.LayoutParams(-1, -2));
        addBouncing(scroll);
        return text;
    }

    static String formatSize(long bytes) {
        if (bytes < 0) return "unknown size";
        if (bytes < 1024) return bytes + " B";
        int unit = (63 - Long.numberOfLeadingZeros(bytes)) / 10;
        return String.format(java.util.Locale.US, "%.1f %sB", (double) bytes / (1L << (unit * 10)),
                " KMGTPE".charAt(unit));
    }
}
