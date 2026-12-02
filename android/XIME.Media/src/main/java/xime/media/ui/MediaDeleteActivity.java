package xime.media.ui;

import android.app.Activity;
import android.app.RecoverableSecurityException;
import android.content.Context;
import android.content.Intent;
import android.content.IntentSender;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.provider.MediaStore;
import android.widget.Toast;

import java.util.Collections;

/**
 * Invisible step for deleting a media store entry the app does not own: the system shows its own question, and only a
 * screen can receive the answer. Not exported.
 */
public final class MediaDeleteActivity extends Activity {
    private static final int ASK = 1;
    private static Runnable pending;

    static void start(Context context, Uri uri, Runnable deleted) {
        pending = deleted;
        Intent intent = new Intent(context, MediaDeleteActivity.class).setData(uri);
        if (MediaActions.activityOf(context) == null) intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        context.startActivity(intent);
    }

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        // Recreated while the question is showing: the answer still arrives.
        if (state != null) return;
        Uri uri = getIntent().getData();
        if (uri == null || Build.VERSION.SDK_INT < 29) {
            finish();
            return;
        }
        try {
            IntentSender question;
            if (Build.VERSION.SDK_INT >= 30) {
                question = MediaStore.createDeleteRequest(getContentResolver(), Collections.singletonList(uri))
                        .getIntentSender();
            } else {
                try {
                    getContentResolver().delete(uri, null, null);
                    end(true);
                    return;
                } catch (RecoverableSecurityException ask) {
                    question = ask.getUserAction().getActionIntent().getIntentSender();
                }
            }
            startIntentSenderForResult(question, ASK, null, 0, 0, 0);
        } catch (IntentSender.SendIntentException | SecurityException | IllegalArgumentException e) {
            Toast.makeText(this, "This file could not be deleted", Toast.LENGTH_SHORT).show();
            end(false);
        }
    }

    @Override
    protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        boolean agreed = request == ASK && result == RESULT_OK;
        // Android 10 only grants access; the delete is still ours to do.
        if (agreed && Build.VERSION.SDK_INT == 29 && getIntent().getData() != null) {
            try {
                agreed = getContentResolver().delete(getIntent().getData(), null, null) > 0;
            } catch (SecurityException e) {
                agreed = false;
            }
        }
        end(agreed);
    }

    private void end(boolean deleted) {
        Runnable after = pending;
        pending = null;
        finish();
        if (deleted && after != null) new android.os.Handler(android.os.Looper.getMainLooper()).post(after);
    }
}
