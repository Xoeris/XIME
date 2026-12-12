package xime.tools.files;

import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.pdf.PdfRenderer;
import android.os.Bundle;
import android.os.ParcelFileDescriptor;
import android.text.Spannable;
import android.text.SpannableStringBuilder;
import android.text.style.RelativeSizeSpan;
import android.text.style.StyleSpan;
import android.text.style.TypefaceSpan;
import android.util.LruCache;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import xime.tools.R;

/** Reads PDF (every page), Markdown (formatted) and the text of Office and OpenDocument files. */
public class DocumentActivity extends FileScreen {
    private PdfRenderer renderer;
    private ParcelFileDescriptor descriptor;

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        if (file == null) return;
        String name = file.getName().toLowerCase(Locale.ROOT);
        boolean markdown = name.endsWith(".md") || name.endsWith(".markdown");
        String editor = getIntent().getStringExtra(XimeFiles.EXTRA_TEXT_EDITOR);
        setFooter(markdown && editor != null ? R.menu.xime_document_edit_menu : R.menu.xime_document_menu, id -> {
            if (id == R.id.xime_document_open_with) {
                XimeFiles.openWith(this, file);
            } else if (id == R.id.xime_document_info) {
                showText(file.getName(), "Location: " + file.getParent() + "\nSize: " + formatSize(file.length()));
            } else if (id == R.id.xime_document_edit) {
                startActivity(new Intent().setClassName(this, editor)
                        .putExtra(XimeFiles.EXTRA_FILE_PATH, file.getAbsolutePath()));
                finish();
            }
        });
        if (name.endsWith(".pdf")) {
            showPdf();
        } else {
            TextView text = addTextView();
            runBusy("Opening", progress -> markdown ? markdown(readText()) : DocumentText.read(file),
                    text::setText, this::failed);
        }
    }

    private void failed(Exception e) {
        showError(e);
    }

    private String readText() throws IOException {
        try (InputStream in = new FileInputStream(file)) {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            byte[] buffer = new byte[16 * 1024];
            for (int n; bytes.size() < DocumentText.LIMIT && (n = in.read(buffer)) != -1; ) bytes.write(buffer, 0, n);
            return new String(bytes.toByteArray(), StandardCharsets.UTF_8);
        }
    }

    private static final Pattern INLINE = Pattern.compile("\\*\\*(.+?)\\*\\*|`([^`]+)`|\\*([^*\\s][^*]*?)\\*");

    /** Headings, lists, bold, italic and code; everything else is shown as written. */
    private static CharSequence markdown(String source) {
        SpannableStringBuilder out = new SpannableStringBuilder();
        boolean code = false;
        for (String line : source.split("\n", -1)) {
            int start = out.length();
            if (line.trim().startsWith("```")) {
                code = !code;
                continue;
            }
            if (code) {
                out.append(line);
                span(out, new TypefaceSpan("monospace"), start);
            } else if (line.matches("#{1,6} .*")) {
                int level = line.indexOf(' ');
                out.append(line.substring(level + 1));
                span(out, new StyleSpan(Typeface.BOLD), start);
                span(out, new RelativeSizeSpan(Math.max(1.05f, 1.75f - 0.2f * level)), start);
            } else {
                String body = line.matches("\\s*[-*+] .*") ? line.replaceFirst("[-*+] ", "• ") : line;
                Matcher m = INLINE.matcher(body);
                int from = 0;
                while (m.find()) {
                    out.append(body, from, m.start());
                    int at = out.length();
                    if (m.group(1) != null) {
                        out.append(m.group(1));
                        span(out, new StyleSpan(Typeface.BOLD), at);
                    } else if (m.group(2) != null) {
                        out.append(m.group(2));
                        span(out, new TypefaceSpan("monospace"), at);
                    } else {
                        out.append(m.group(3));
                        span(out, new StyleSpan(Typeface.ITALIC), at);
                    }
                    from = m.end();
                }
                out.append(body.substring(from));
            }
            out.append('\n');
        }
        return out;
    }

    private static void span(SpannableStringBuilder out, Object style, int start) {
        out.setSpan(style, start, out.length(), Spannable.SPAN_EXCLUSIVE_EXCLUSIVE);
    }

    private void showPdf() {
        try {
            descriptor = ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY);
            renderer = new PdfRenderer(descriptor);
        } catch (IOException | SecurityException e) {
            showText("PDF", e instanceof SecurityException
                    ? "This PDF is password-protected. Use \"Open with\"." : "This PDF cannot be read.");
            return;
        }
        int width = getResources().getDisplayMetrics().widthPixels;
        int pages = renderer.getPageCount();
        // Holds the few pages around the screen; older ones are drawn again when scrolled back to.
        LruCache<Integer, Bitmap> cache = new LruCache<>(5);
        RecyclerView list = new RecyclerView(this);
        list.setLayoutManager(new LinearLayoutManager(this));
        list.setClipToPadding(false);
        list.setAdapter(new RecyclerView.Adapter<RecyclerView.ViewHolder>() {
            @NonNull
            @Override
            public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
                ImageView page = new ImageView(parent.getContext());
                RecyclerView.LayoutParams params = new RecyclerView.LayoutParams(-1, Math.round(width * 1.414f));
                params.bottomMargin = Math.round(8 * getResources().getDisplayMetrics().density);
                page.setLayoutParams(params);
                page.setScaleType(ImageView.ScaleType.FIT_CENTER);
                return new RecyclerView.ViewHolder(page) {
                };
            }

            @Override
            public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
                ImageView view = (ImageView) holder.itemView;
                view.setTag(position);
                view.setContentDescription("Page " + (position + 1) + " of " + pages);
                Bitmap ready = cache.get(position);
                view.setImageBitmap(ready);
                if (ready != null) return;
                worker.execute(() -> {
                    Bitmap bitmap = render(position, width);
                    if (bitmap == null) return;
                    main.post(() -> {
                        cache.put(position, bitmap);
                        if (Integer.valueOf(position).equals(view.getTag())) {
                            view.getLayoutParams().height = bitmap.getHeight();
                            view.setImageBitmap(bitmap);
                            view.requestLayout();
                        }
                    });
                });
            }

            @Override
            public int getItemCount() {
                return pages;
            }
        });
        list.addOnScrollListener(new RecyclerView.OnScrollListener() {
            @Override
            public void onScrolled(@NonNull RecyclerView view, int dx, int dy) {
                int at = ((LinearLayoutManager) view.getLayoutManager()).findFirstVisibleItemPosition();
                header.setTitle((at + 1) + " / " + pages + "  " + file.getName());
            }
        });
        addBouncing(list);
    }

    /** Runs on the worker thread, which is the only one that touches the renderer after it is made. */
    private Bitmap render(int index, int width) {
        if (renderer == null || Thread.currentThread().isInterrupted()) return null;
        try (PdfRenderer.Page page = renderer.openPage(index)) {
            int height = Math.max(1, Math.round(width * (float) page.getHeight() / page.getWidth()));
            Bitmap bitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888);
            bitmap.eraseColor(Color.WHITE);
            page.render(bitmap, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY);
            return bitmap;
        }
    }

    @Override
    void closeWorker() {
        if (renderer == null) {
            super.closeWorker();
            return;
        }
        // Closed on the worker, after any page being drawn has finished.
        worker.execute(() -> {
            renderer.close();
            renderer = null;
            try {
                descriptor.close();
            } catch (IOException ignored) {
            }
        });
        worker.shutdown();
    }
}
