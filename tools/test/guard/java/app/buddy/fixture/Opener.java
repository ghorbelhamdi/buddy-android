package app.buddy.fixture;

import android.content.Context;
import android.content.Intent;

/** Starts Hidden through a class constant, which the declared rule has to catch. */
final class Opener {
    private Opener() {
    }

    static Intent open(Context c) {
        return new Intent(c, Hidden.class);
    }
}
