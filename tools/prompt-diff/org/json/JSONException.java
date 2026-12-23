package org.json;

/** Stand-in for tools/prompt-diff.sh, as Android's jar has no code. */
public class JSONException extends Exception {
    public JSONException(String s) {
        super(s);
    }
}
