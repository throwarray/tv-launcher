package dev.throwarray.livetiledemo;

import android.app.Activity;
import android.os.Bundle;
import android.view.Gravity;
import android.widget.TextView;

public class DemoActivity extends Activity {
    @Override
    protected void onCreate(Bundle b) {
        super.onCreate(b);
        TextView t = new TextView(this);
        t.setText("Live Tile Demo\n\nIn the launcher: Menu > Add widget > pick \"Demo Clock\", \"Demo Status\" or \"Cookie Clicker\" "
                + "(they're listed as live tiles), approve the app once, and they come alive on Home.\n\n"
                + "Now Playing also needs notification access for this app, to read titles:\n"
                + "adb shell cmd notification allow_listener dev.throwarray.livetiledemo/dev.throwarray.livetiledemo.MediaListener");
        t.setTextSize(22);
        t.setGravity(Gravity.CENTER);
        t.setPadding(80, 80, 80, 80);
        setContentView(t);
    }
}
