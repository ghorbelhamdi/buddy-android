package app.buddy.assistant;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URL;
import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.security.SecureRandom;
import java.util.Base64;
import java.util.HashMap;
import java.util.Map;

/**
 * Browser-based OAuth 2.1 + PKCE (S256) authorization for remote MCP servers.
 * Discovers authorization metadata (RFC 9728 / RFC 8414), optionally registers a public client dynamically (RFC 7591),
 * opens the user's browser, receives the callback on a temporary loopback port (127.0.0.1), and exchanges the code
 * for an access token stored in Buddy's encrypted Secrets store.
 */
final class McpOAuth {
    private static final int TIMEOUT_MS = 180_000;

    private McpOAuth() {
    }

    /** Runs the full browser OAuth flow and returns the Bearer access token. */
    static String authorize(Context c, String mcpUrl, String manualClientId) throws Exception {
        URIInfo u = URIInfo.from(mcpUrl);
        JSONObject meta = discoverMetadata(mcpUrl, u);
        String authEndpoint = meta.optString("authorization_endpoint", "");
        String tokenEndpoint = meta.optString("token_endpoint", "");
        if (authEndpoint.isEmpty() || tokenEndpoint.isEmpty()) {
            throw new Exception("This server doesn't advertise OAuth endpoints. Use a token/PAT instead.");
        }

        try (ServerSocket server = new ServerSocket(0, 1, InetAddress.getByName("127.0.0.1"))) {
            server.setSoTimeout(TIMEOUT_MS);
            int port = server.getLocalPort();
            String redirectUri = "http://127.0.0.1:" + port + "/callback";

            String clientId = manualClientId != null ? manualClientId.trim() : "";
            if (clientId.isEmpty()) {
                String regEndpoint = meta.optString("registration_endpoint", "");
                if (!regEndpoint.isEmpty()) {
                    clientId = registerClient(regEndpoint, redirectUri);
                }
            }
            if (clientId.isEmpty()) {
                throw new Exception("This server requires a pre-registered OAuth Client ID. Enter one above or use a token.");
            }

            String verifier = randomBase64(32);
            String challenge = s256(verifier);
            String state = randomBase64(16);

            StringBuilder auth = new StringBuilder(authEndpoint)
                    .append(authEndpoint.contains("?") ? "&" : "?")
                    .append("response_type=code")
                    .append("&client_id=").append(enc(clientId))
                    .append("&redirect_uri=").append(enc(redirectUri))
                    .append("&state=").append(enc(state))
                    .append("&code_challenge=").append(enc(challenge))
                    .append("&code_challenge_method=S256");

            Intent browser = new Intent(Intent.ACTION_VIEW, Uri.parse(auth.toString()))
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            c.startActivity(browser);

            Map<String, String> params = waitForCallback(server);
            String err = params.get("error");
            if (err != null && !err.isEmpty()) {
                String desc = params.get("error_description");
                throw new Exception(desc != null && !desc.isEmpty() ? desc : err);
            }
            if (!state.equals(params.get("state"))) {
                throw new Exception("OAuth state mismatch. Please try again.");
            }
            String code = params.get("code");
            if (code == null || code.isEmpty()) {
                throw new Exception("No authorization code received.");
            }

            String form = "grant_type=authorization_code"
                    + "&code=" + enc(code)
                    + "&redirect_uri=" + enc(redirectUri)
                    + "&client_id=" + enc(clientId)
                    + "&code_verifier=" + enc(verifier);
            JSONObject tok = postForm(tokenEndpoint, form);
            String access = tok.optString("access_token", "");
            if (access.isEmpty()) {
                throw new Exception(tok.optString("error_description", "Token exchange didn't return an access token."));
            }
            return access;
        }
    }

    private static JSONObject discoverMetadata(String mcpUrl, URIInfo u) throws Exception {
        // 1. Try RFC 9728 protected resource metadata
        String[] prUrls = {
                u.origin + "/.well-known/oauth-protected-resource" + u.path,
                u.origin + "/.well-known/oauth-protected-resource"
        };
        String authOrigin = u.origin;
        for (String prUrl : prUrls) {
            JSONObject pr = getJsonOrNull(prUrl);
            if (pr != null) {
                JSONArray as = pr.optJSONArray("authorization_servers");
                if (as != null && as.length() > 0) {
                    authOrigin = as.optString(0, authOrigin).replaceAll("/+$", "");
                    break;
                }
            }
        }
        // 2. Try RFC 8414 authorization server metadata (and OpenID fallback)
        String[] asUrls = {
                authOrigin + "/.well-known/oauth-authorization-server",
                authOrigin + "/.well-known/openid-configuration",
                u.origin + "/.well-known/oauth-authorization-server"
        };
        for (String asUrl : asUrls) {
            JSONObject meta = getJsonOrNull(asUrl);
            if (meta != null && meta.has("authorization_endpoint")) return meta;
        }
        // 3. Direct Google convenience fallback when MCP URL isn't self-describing
        if (mcpUrl.contains("googleapis.com") || mcpUrl.contains("accounts.google.com")) {
            return new JSONObject()
                    .put("authorization_endpoint", "https://accounts.google.com/o/oauth2/v2/auth")
                    .put("token_endpoint", "https://oauth2.googleapis.com/token");
        }
        return new JSONObject();
    }

    private static String registerClient(String regUrl, String redirectUri) throws Exception {
        JSONObject req = new JSONObject()
                .put("client_name", "Buddy")
                .put("redirect_uris", new JSONArray().put(redirectUri))
                .put("grant_types", new JSONArray().put("authorization_code").put("refresh_token"))
                .put("response_types", new JSONArray().put("code"))
                .put("token_endpoint_auth_method", "none");
        HttpURLConnection con = (HttpURLConnection) new URL(regUrl).openConnection();
        con.setRequestMethod("POST");
        con.setConnectTimeout(15_000);
        con.setReadTimeout(20_000);
        con.setRequestProperty("Content-Type", "application/json");
        con.setDoOutput(true);
        byte[] body = req.toString().getBytes(StandardCharsets.UTF_8);
        try (OutputStream o = con.getOutputStream()) {
            o.write(body);
        }
        try {
            int code = con.getResponseCode();
            if (code >= 400) return "";
            String text = readStream(con.getInputStream());
            return new JSONObject(text).optString("client_id", "");
        } finally {
            con.disconnect();
        }
    }

    private static Map<String, String> waitForCallback(ServerSocket server) throws Exception {
        try (Socket sock = server.accept()) {
            sock.setSoTimeout(15_000);
            BufferedReader r = new BufferedReader(new InputStreamReader(sock.getInputStream(), StandardCharsets.UTF_8));
            String line = r.readLine();
            String query = "";
            if (line != null && line.startsWith("GET ")) {
                String path = line.split(" ")[1];
                int q = path.indexOf('?');
                if (q >= 0) query = path.substring(q + 1);
            }
            // Drain headers
            while (line != null && !line.isEmpty()) line = r.readLine();

            String html = "<!doctype html><html><body style='font-family:sans-serif;padding:32px;text-align:center'>"
                    + "<h2>Signed in to Buddy</h2><p>You can close this tab and return to Buddy.</p></body></html>";
            byte[] hb = html.getBytes(StandardCharsets.UTF_8);
            OutputStream o = sock.getOutputStream();
            o.write(("HTTP/1.1 200 OK\r\nContent-Type: text/html; charset=utf-8\r\nContent-Length: "
                    + hb.length + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.UTF_8));
            o.write(hb);
            o.flush();

            Map<String, String> out = new HashMap<>();
            for (String pair : query.split("&")) {
                if (pair.isEmpty()) continue;
                int eq = pair.indexOf('=');
                if (eq < 0) continue;
                out.put(URLDecoder.decode(pair.substring(0, eq), "UTF-8"),
                        URLDecoder.decode(pair.substring(eq + 1), "UTF-8"));
            }
            return out;
        }
    }

    private static JSONObject getJsonOrNull(String url) {
        HttpURLConnection con = null;
        try {
            con = (HttpURLConnection) new URL(url).openConnection();
            con.setConnectTimeout(10_000);
            con.setReadTimeout(12_000);
            con.setRequestProperty("Accept", "application/json");
            if (con.getResponseCode() >= 400) return null;
            return new JSONObject(readStream(con.getInputStream()));
        } catch (Exception e) {
            return null;
        } finally {
            if (con != null) con.disconnect();
        }
    }

    private static JSONObject postForm(String url, String form) throws Exception {
        HttpURLConnection con = (HttpURLConnection) new URL(url).openConnection();
        con.setRequestMethod("POST");
        con.setConnectTimeout(15_000);
        con.setReadTimeout(20_000);
        con.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
        con.setRequestProperty("Accept", "application/json");
        con.setDoOutput(true);
        byte[] body = form.getBytes(StandardCharsets.UTF_8);
        try (OutputStream o = con.getOutputStream()) {
            o.write(body);
        }
        try {
            int code = con.getResponseCode();
            InputStream in = code >= 400 ? con.getErrorStream() : con.getInputStream();
            String text = in == null ? "{}" : readStream(in);
            if (code >= 400) {
                JSONObject e = new JSONObject(text);
                throw new Exception(e.optString("error_description", e.optString("error", "HTTP " + code)));
            }
            return new JSONObject(text);
        } finally {
            con.disconnect();
        }
    }

    private static String readStream(InputStream in) throws Exception {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        byte[] buf = new byte[4096];
        int n;
        while ((n = in.read(buf)) > 0) b.write(buf, 0, n);
        in.close();
        return b.toString("UTF-8");
    }

    private static String randomBase64(int bytes) {
        byte[] b = new byte[bytes];
        new SecureRandom().nextBytes(b);
        return Base64.getUrlEncoder().withoutPadding().encodeToString(b);
    }

    private static String s256(String input) throws Exception {
        byte[] digest = MessageDigest.getInstance("SHA-256").digest(input.getBytes(StandardCharsets.US_ASCII));
        return Base64.getUrlEncoder().withoutPadding().encodeToString(digest);
    }

    private static String enc(String s) throws Exception {
        return URLEncoder.encode(s, "UTF-8");
    }

    private static final class URIInfo {
        final String origin;
        final String path;

        private URIInfo(String origin, String path) {
            this.origin = origin;
            this.path = path;
        }

        static URIInfo from(String raw) throws Exception {
            URL u = new URL(raw);
            String port = u.getPort() > 0 ? ":" + u.getPort() : "";
            String p = u.getPath() == null ? "" : u.getPath().replaceAll("/+$", "");
            return new URIInfo(u.getProtocol() + "://" + u.getHost() + port, p);
        }
    }
}
