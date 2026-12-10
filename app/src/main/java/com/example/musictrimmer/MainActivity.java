package com.example.musictrimmer;

import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.LinearLayout;
import android.widget.TextView;

public final class MainActivity extends Activity {
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout content = new LinearLayout(this);
        content.setOrientation(LinearLayout.VERTICAL);
        content.setGravity(Gravity.CENTER);
        int padding = (int) (24 * getResources().getDisplayMetrics().density);
        content.setPadding(padding, padding, padding, padding);

        TextView title = new TextView(this);
        title.setText("MusicTrimmer");
        title.setTextSize(28);
        title.setGravity(Gravity.CENTER);

        TextView message = new TextView(this);
        message.setText("Example app build succeeded.\nTrack search and audio trimming come next.");
        message.setTextSize(16);
        message.setGravity(Gravity.CENTER);
        message.setPadding(0, padding / 2, 0, 0);

        content.addView(title);
        content.addView(message);
        setContentView(content);
    }
}
