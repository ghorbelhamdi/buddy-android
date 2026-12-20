"""Run ChatActivity's composer initialization on a JDK without Android (issue #153)."""
from pathlib import Path
import subprocess
import tempfile


# Execute the actual initialization and watcher in order. The field only notifies
# listeners already registered when setText runs, just like the Android view.
source = (Path(__file__).resolve().parents[1] /
          'app/src/main/java/app/buddy/assistant/ChatActivity.java').read_text()
start = source.index('String draft = getIntent()')
end = source.index('// and the files attached to it', start)
init = source[start:end].replace('android.text.Editable', 'String').replace('android.text.TextWatcher', 'Watcher')

harness = '''
class DraftTest {
    interface Watcher {
        void beforeTextChanged(CharSequence s, int a, int b, int c);
        void onTextChanged(CharSequence s, int a, int b, int c);
        void afterTextChanged(String s);
    }
    static class Field {
        String text = "";
        Watcher watcher;
        void setText(String s) { text = s; if (watcher != null) watcher.afterTextChanged(s); }
        void setSelection(int i) { if (i < 0 || i > text.length()) throw new AssertionError(i); }
        void addTextChangedListener(Watcher w) { watcher = w; }
        void post(Runnable r) { r.run(); }
    }
    static class ManualMic {
        static final String DOTS = "•••";
        boolean active() { return false; }
        void reshow() {}
    }
    static final java.util.Map<String, String> KEPT = new java.util.HashMap<>();
    final ManualMic manualMic = new ManualMic();
    final Field input = new Field();
    final DraftTest ses = this;
    final String id, incoming;
    DraftTest getIntent() { return this; }
    String getStringExtra(String key) { return incoming; }
    String getString(String key) { return input.text; }
    int getInt(String key, int fallback) { return fallback; }
    DraftTest(String id, String incoming, DraftTest state) {
        this.id = id;
        this.incoming = incoming;
''' + init + '''
    }
    void expect(String expected) {
        if (!expected.equals(input.text)) throw new AssertionError("Expected " + expected + ", got [" + input.text + "]");
    }
    public static void main(String[] args) {
        String note = "  change the path 📝  ";
        new DraftTest("a", note, null).expect(note); // from bubble, back without editing
        new DraftTest("b", null, null).expect("");
        DraftTest reopened = new DraftTest("a", null, null);
        reopened.expect(note);
        reopened.input.setText("edited");
        DraftTest rotated = new DraftTest("a", note, reopened);
        rotated.expect("edited");
        rotated.input.setText(""); // send or clear
        new DraftTest("a", null, null).expect("");
    }
}
'''

with tempfile.TemporaryDirectory() as tmp:
    test = Path(tmp) / 'DraftTest.java'
    test.write_text(harness)
    subprocess.run(['javac', '-encoding', 'UTF-8', str(test)], check=True)
    subprocess.run(['java', '-cp', tmp, 'DraftTest'], check=True)
