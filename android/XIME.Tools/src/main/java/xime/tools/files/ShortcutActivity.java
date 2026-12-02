package xime.tools.files;

import android.app.Activity;
import android.os.Bundle;
import android.widget.Toast;

import java.io.File;

/** Where a pinned file shortcut lands: opens the file on its usual screen. Not exported. */
public final class ShortcutActivity extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        String path = getIntent().getStringExtra(XimeFiles.EXTRA_FILE_PATH);
        if (path != null && new File(path).isFile()) XimeFiles.open(this, new File(path), null, null);
        else Toast.makeText(this, "The file is no longer there", Toast.LENGTH_SHORT).show();
        finish();
    }
}
