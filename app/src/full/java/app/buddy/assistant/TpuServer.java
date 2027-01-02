package app.buddy.assistant;

import com.google.ai.edge.litertlm.LiteRtLmJni;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.BufferedInputStream;
import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

/**
 * A model on the Pixel's TPU (Google's LiteRT-LM), behind the same local address and the same requests as llama.cpp's server:
 * OnPhone starts, slows, stops and asks it just like that one. It is a program of its own (app_process with Buddy's APK, see
 * TpuEngine.launch), not a part of Buddy's process: it holds GBs, and a crash of the library ends only this.
 *
 * One request at a time; each is read from its start, which takes the TPU about a second for 2,400 tokens.
 */
public final class TpuServer {
    private static final int MOST = 8 << 20;
    private static long engine;
    private static String model, key;
    private static int window;

    private TpuServer() {
    }

    /** port, model's id, model's file, folder of the libraries, folder for its caches, window. The key is in LLAMA_API_KEY. */
    public static void main(String[] a) {
        try {
            int port = Integer.parseInt(a[0]);
            model = a[1];
            window = Integer.parseInt(a[5]);
            key = System.getenv("LLAMA_API_KEY");
            if (key == null || key.isEmpty()) throw new IOException("no key");
            for (String lib : new String[]{"libLiteRt.so", "liblitertlm_jni.so"}) System.load(new File(a[3], lib).getPath());
            LiteRtLmJni.nativeSetMinLogSeverity(3);
            engine = LiteRtLmJni.nativeCreateEngine(a[2], "NPU", "", "", -1, -1, a[4], false, null, a[3], "", "", -1, -1, -1, -1,
                    null, null, null, null, null, null, null, null);
            ServerSocket s = new ServerSocket(port, 16, InetAddress.getByName("127.0.0.1"));
            System.out.println("server is listening on http://127.0.0.1:" + port); // (EngineTurn.listens looks for this line)
            while (true) {
                final Socket c = s.accept();
                Thread t = new Thread(() -> serve(c), "request");
                t.setDaemon(true);
                t.start();
            }
        } catch (Throwable e) {
            System.out.println("error: the TPU's engine didn't start: " + (e.getMessage() == null ? e.toString() : e.getMessage()));
            System.exit(1);
        }
    }

    private static void serve(Socket c) {
        try (Socket closed = c) {
            c.setSoTimeout(30_000);
            InputStream in = new BufferedInputStream(c.getInputStream());
            OutputStream out = c.getOutputStream();
            String[] first = line(in).split(" ");
            int length = 0;
            boolean may = false;
            for (String l; !(l = line(in)).isEmpty(); ) {
                int at = l.indexOf(':');
                if (at < 0) continue;
                String n = l.substring(0, at).trim().toLowerCase(java.util.Locale.ROOT), v = l.substring(at + 1).trim();
                if ("content-length".equals(n)) length = Integer.parseInt(v);
                else if ("authorization".equals(n)) may = same(v, "Bearer " + key);
            }
            String path = first.length > 1 ? first[1] : "";
            if ("/health".equals(path)) {
                answer(out, 200, new JSONObject().put("status", "ok"));
                return;
            }
            if (length < 0 || length > MOST) {
                answer(out, 413, TpuWire.error(413, "The request is too big.", 0, 0));
                return;
            }
            if (!may) { // (before any room is made for what it sends)
                answer(out, 401, TpuWire.error(401, "Invalid API Key", 0, 0));
                return;
            }
            byte[] body = new byte[length];
            for (int n = 0, r; n < length; n += r) if ((r = in.read(body, n, length - n)) < 0) throw new EOFException();
            if ("POST".equals(first[0]) && path.matches("(/v1)?/chat/completions")) {
                TpuWire w;
                try {
                    w = new TpuWire(new JSONObject(new String(body, StandardCharsets.UTF_8)));
                } catch (JSONException e) { // (told here: below the connection is closed)
                    answer(out, 400, TpuWire.error(400, String.valueOf(e.getMessage()), 0, 0));
                    return;
                }
                chat(in, out, c, w); // (temperature and thinking are the model's own: the library's settings for them aren't set)
            } else if ("/slots".equals(path)) answer(out, 200, TpuWire.slots(task, working, wrote));
            else answer(out, 404, TpuWire.error(404, "Not here.", 0, 0));
        } catch (IOException | JSONException | RuntimeException e) { // (who asked hung up, or sent something that isn't a request)
            System.out.println("request: " + e);
        }
    }

    private static boolean same(String a, String b) {
        return MessageDigest.isEqual(a.getBytes(StandardCharsets.UTF_8), b.getBytes(StandardCharsets.UTF_8));
    }

    private static final Object TURN = new Object();
    /** For /slots: how many requests were begun, whether one is being answered, and the tokens of its answer so far. */
    private static volatile int task = -1, wrote;
    private static volatile boolean working;

    private static void chat(InputStream in, OutputStream out, Socket c, TpuWire w) throws IOException, JSONException {
        synchronized (TURN) { // (the TPU takes one conversation at a time)
            final LinkedBlockingQueue<String[]> events = new LinkedBlockingQueue<>(); // {kind, text}
            long talk = 0;
            boolean over = false, begun = false;
            String id = "chatcmpl-" + Long.toHexString(System.nanoTime());
            long from = System.nanoTime(), first = 0;
            wrote = 0;
            task++;
            working = true;
            try {
                talk = LiteRtLmJni.nativeCreateConversation(engine, null, w.history.toString(), w.tools.toString(), null, "{}", false, null,
                        null, null, null, false, w.most, null, false, null, null, null);
                LiteRtLmJni.nativeSendMessageAsync(talk, w.message.toString(), "{}", new LiteRtLmJni.JniMessageCallback() {
                    @Override
                    public void onMessage(String message) {
                        events.add(new String[]{"piece", message});
                    }

                    @Override
                    public void onDone(String message) {
                        events.add(new String[]{"done", message});
                    }

                    @Override
                    public void onError(int code, String message) {
                        events.add(new String[]{"error", message});
                    }
                }, null, null, null, null, w.most, null, 0, null, 0, null);
                int pieces = 0;
                c.setSoTimeout(1);
                while (!over) {
                    String[] e;
                    try {
                        e = events.poll(500, TimeUnit.MILLISECONDS);
                    } catch (InterruptedException x) {
                        throw new IOException(x);
                    }
                    if (e == null) {
                        gone(in);
                        continue;
                    }
                    if ("error".equals(e[0])) {
                        over = true;
                        JSONObject left = w.words();
                        if (begun && left != null) event(out, TpuWire.chunk(id, model, left, null));
                        fail(out, begun, e[1], w);
                        return;
                    }
                    if ("piece".equals(e[0])) {
                        if (first == 0) first = System.nanoTime();
                        JSONObject delta = w.piece(e[1]);
                        if (delta == null && !w.holds()) continue;
                        wrote = ++pieces;
                        if (!w.stream) continue;
                        if (!begun) {
                            begun = true;
                            out.write(("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nCache-Control: no-cache\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                            event(out, TpuWire.chunk(id, model, new JSONObject().put("role", "assistant"), null));
                        }
                        // (kept back, as it may be a call: an empty piece, or a Stop meanwhile wouldn't be noticed)
                        event(out, TpuWire.chunk(id, model, delta == null ? new JSONObject() : delta, null));
                        continue;
                    }
                    over = true;
                    JSONObject rest = w.rest();
                    JSONObject usage = TpuWire.usage(LiteRtLmJni.nativeConversationGetTokenCount(talk), pieces + w.uncounted);
                    if (first != 0 && w.uncounted == 0) System.out.println(TpuWire.speed(usage, first - from, System.nanoTime() - first));
                    String why = w.reason(e[1], pieces, LiteRtLmJni.nativeConversationGetTokenCount(talk), window);
                    if (!w.stream) {
                        answer(out, 200, w.whole(id, model, why, usage));
                        return;
                    }
                    if (!begun) out.write(("HTTP/1.1 200 OK\r\nContent-Type: text/event-stream\r\nCache-Control: no-cache\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
                    if (rest != null) event(out, TpuWire.chunk(id, model, rest, null));
                    event(out, TpuWire.chunk(id, model, new JSONObject(), why));
                    if (w.usage) event(out, TpuWire.chunk(id, model, new JSONObject(), null).put("choices", new org.json.JSONArray()).put("usage", usage));
                    out.write("data: [DONE]\n\n".getBytes(StandardCharsets.US_ASCII));
                    out.flush();
                }
            } catch (com.google.ai.edge.litertlm.LiteRtLmJniException e) {
                over = true; // (nothing was started)
                fail(out, begun, e.getMessage(), w);
            } finally {
                working = false;
                if (talk != 0) {
                    if (!over) end(talk, events);
                    LiteRtLmJni.nativeDeleteConversation(talk);
                }
            }
        }
    }

    /** Whoever asked may hang up while the answer is made: then nobody reads it. */
    private static void gone(InputStream in) throws IOException {
        try {
            if (in.read() < 0) throw new EOFException("hung up");
        } catch (java.net.SocketTimeoutException stillThere) {
        }
    }

    /** Ends an answer under way; its conversation may only go once the library is done with it. */
    private static void end(long talk, LinkedBlockingQueue<String[]> events) {
        LiteRtLmJni.nativeConversationCancelProcess(talk);
        try {
            for (String[] e; (e = events.poll(20, TimeUnit.SECONDS)) != null; ) if (!"piece".equals(e[0])) return;
        } catch (InterruptedException ignored) {
        }
        System.out.println("error: an answer didn't end when asked to");
        System.exit(1); // (OnPhone starts it again with the next request)
    }

    /** The library's error: as an answer, or in the stream once that has begun. */
    private static void fail(OutputStream out, boolean begun, String why, TpuWire w) throws IOException, JSONException {
        System.out.println("error: " + why);
        int tokens = TpuWire.tooLong(why, w, window);
        JSONObject e = tokens > 0 ? TpuWire.error(400, "request (" + tokens + " tokens) exceeds the available context size (" + window + " tokens), try increasing it", tokens, window)
                : TpuWire.error(500, why == null ? "The model stopped without a word." : why, 0, 0);
        if (begun) event(out, e);
        else answer(out, tokens > 0 ? 400 : 500, e);
    }

    private static void event(OutputStream out, JSONObject o) throws IOException {
        out.write(("data: " + o + "\n\n").getBytes(StandardCharsets.UTF_8));
        out.flush();
    }

    private static void answer(OutputStream out, int code, Object o) throws IOException {
        byte[] b = o.toString().getBytes(StandardCharsets.UTF_8);
        out.write(("HTTP/1.1 " + code + (code == 200 ? " OK" : " Error") + "\r\nContent-Type: application/json\r\nContent-Length: " + b.length
                + "\r\nConnection: close\r\n\r\n").getBytes(StandardCharsets.US_ASCII));
        out.write(b);
        out.flush();
    }

    private static String line(InputStream in) throws IOException {
        ByteArrayOutputStream b = new ByteArrayOutputStream();
        for (int c; (c = in.read()) != '\n'; ) {
            if (c < 0) throw new EOFException();
            if (b.size() > 16384) throw new IOException("a line too long");
            if (c != '\r') b.write(c);
        }
        return b.toString("UTF-8");
    }
}
