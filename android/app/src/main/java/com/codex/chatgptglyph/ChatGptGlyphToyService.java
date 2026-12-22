package com.codex.chatgptglyph;

import android.app.Service;
import android.content.Intent;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.os.Message;
import android.os.Messenger;

import com.nothing.ketchum.GlyphToy;

/** System Toy binding; the existing singleton remains the sole SDK owner. */
public final class ChatGptGlyphToyService extends Service {
    private final Object owner = new Object();
    private final Messenger messenger = new Messenger(new Handler(Looper.getMainLooper()) {
        @Override public void handleMessage(Message message) {
            if (message.what != GlyphToy.MSG_GLYPH_TOY) {
                super.handleMessage(message);
                return;
            }
            String event = message.getData().getString(GlyphToy.MSG_GLYPH_TOY_DATA);
            if (GlyphToy.EVENT_AOD.equals(event)) {
                GlyphMatrixController.get(ChatGptGlyphToyService.this).setToyAod(owner);
            }
        }
    });

    @Override public IBinder onBind(Intent intent) {
        GlyphMatrixController.get(this).selectToy(owner);
        ChatGptNotificationListener.requestEvaluation(this);
        return messenger.getBinder();
    }

    @Override public boolean onUnbind(Intent intent) {
        GlyphMatrixController.get(this).unselectToy(owner);
        return false;
    }

    @Override public void onDestroy() {
        GlyphMatrixController.get(this).unselectToy(owner);
        super.onDestroy();
    }
}
