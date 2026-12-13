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
        t.setText("Live Tile Demo\n\nIn the launcher: Menu > Add widget > pick \"Demo Clock\" or \"Cookie Clicker\" "
                + "(they're listed as live tiles), approve the app once, and they come alive on Home.");
        t.setTextSize(22);
        t.setGravity(Gravity.CENTER);
        t.setPadding(80, 80, 80, 80);
        setContentView(t);
    }
}
