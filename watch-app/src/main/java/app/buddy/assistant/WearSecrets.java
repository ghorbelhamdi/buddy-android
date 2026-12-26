package app.buddy.assistant;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;
import java.security.KeyStore;
import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

/**
 * What the watch app keeps: which phone it belongs to, the key the two share, and the user's few choices. The key is sealed
 * with one in Android's Keystore, so a copy of the app's files alone doesn't hold it. None of this is in a backup.
 */
final class WearSecrets {
    private static final String ALIAS = "buddy_watch";
    /** The settings: read answers aloud, vibrate, send spoken words after two seconds. */
    static final String ALOUD = "aloud", BUZZ = "buzz", AUTO = "auto";

    private WearSecrets() {
    }

    static SharedPreferences sp(Context c) {
        return c.getSharedPreferences("watch", Context.MODE_PRIVATE);
    }

    static boolean on(Context c, String setting) {
        return sp(c).getBoolean(setting, !ALOUD.equals(setting));
    }

    static void set(Context c, String setting, boolean on) {
        sp(c).edit().putBoolean(setting, on).apply();
    }

    /** Keeps a phone in place of the one before. */
    static synchronized void keep(Context c, String address, String name, String service, byte[] id, byte[] key) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, own());
        byte[] sealed = cipher.doFinal(key);
        boolean kept = sp(c).edit().putString("address", address).putString("name", name).putString("service", service)
                .putString("id", WatchWire.hex(id))
                .putString("key", Base64.encodeToString(cipher.getIV(), Base64.NO_WRAP) + ":" + Base64.encodeToString(sealed, Base64.NO_WRAP))
                .commit();
        if (!kept) throw new java.io.IOException("nothing can be saved");
    }

    static boolean paired(Context c) {
        return sp(c).contains("key");
    }

    static void forget(Context c) {
        sp(c).edit().remove("address").remove("name").remove("service").remove("id").remove("key").apply();
    }

    static String address(Context c) {
        return sp(c).getString("address", "");
    }

    static String name(Context c) {
        return sp(c).getString("name", "");
    }

    /** The service of the app on that phone (WatchWire.services), "" when it was added before there were two. */
    static String service(Context c) {
        return sp(c).getString("service", "");
    }

    static void service(Context c, String service) {
        if (!service.equals(service(c))) sp(c).edit().putString("service", service).apply();
    }

    static byte[] id(Context c) {
        return WatchWire.bytes(sp(c).getString("id", ""));
    }

    /** The key, or null when it can't be read any more. */
    static synchronized byte[] key(Context c) {
        String s = sp(c).getString("key", "");
        int at = s.indexOf(':');
        if (at < 0) return null;
        try {
            Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
            cipher.init(Cipher.DECRYPT_MODE, own(), new GCMParameterSpec(128, Base64.decode(s.substring(0, at), Base64.NO_WRAP)));
            return cipher.doFinal(Base64.decode(s.substring(at + 1), Base64.NO_WRAP));
        } catch (Exception e) {
            return null;
        }
    }

    private static SecretKey own() throws Exception {
        KeyStore ks = KeyStore.getInstance("AndroidKeyStore");
        ks.load(null);
        if (!ks.containsAlias(ALIAS)) {
            KeyGenerator g = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore");
            g.init(new KeyGenParameterSpec.Builder(ALIAS, KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                    .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                    .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                    .build());
            g.generateKey();
        }
        return (SecretKey) ks.getKey(ALIAS, null);
    }
}
