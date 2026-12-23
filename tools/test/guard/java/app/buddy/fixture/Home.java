package app.buddy.fixture;

import android.app.Activity;
import android.content.Intent;
import android.os.Bundle;
import android.util.Log;

/** Declared in the manifest. It starts the declared service, and logs a command that only looks like 'pm install'. */
public class Home extends Activity {
    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        startService(new Intent(this, Worker.class));
        Log.i("fixture", "npm install -g x");
    }
}
