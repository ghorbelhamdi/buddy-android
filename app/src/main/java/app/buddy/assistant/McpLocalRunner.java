package app.buddy.assistant;

import android.content.Context;

import org.json.JSONArray;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.HashMap;
import java.util.Map;

/**
 * Starts, monitors, and stops local stdio MCP servers bridged over Streamable HTTP (127.0.0.1) inside Buddy's Linux
 * (proot). Keeps the proot Process alive directly (because proot runs with --kill-on-exit) and captures recent output
 * so connection failures show real stderr instead of a vague "Connection refused".
 */
final class McpLocalRunner {
    private static final class Proc {
        final Process process;
        final StringBuilder log = new StringBuilder();

        Proc(Process process) {
            this.process = process;
        }

        void append(String line) {
            synchronized (log) {
                log.append(line).append('\n');
                if (log.length() > 6000) log.delete(0, log.length() - 4000);
            }
        }

        String tail() {
            synchronized (log) {
                String s = log.toString().trim();
                return s.length() > 600 ? "…" + s.substring(s.length() - 600) : s;
            }
        }
    }

    private static final Map<String, Proc> RUNNING = new HashMap<>();

    private McpLocalRunner() {
    }

    static synchronized boolean isRunning(String id) {
        Proc p = RUNNING.get(id);
        if (p == null) return false;
        if (!p.process.isAlive()) {
            RUNNING.remove(id);
            return false;
        }
        return true;
    }

    static synchronized void stop(String id) {
        Proc p = RUNNING.remove(id);
        if (p != null) Linux.killTree(p.process);
    }

    /**
     * Starts {@code command} in Buddy's Linux, polls {@code url} until MCP tools/list answers (up to ~45s to allow
     * first-time npx/uvx download), and returns the discovered tools. Throws with clear context on failure.
     */
    static JSONArray startAndDiscover(Context c, String id, String command, String url) throws Exception {
        if (!Linux.installed(c)) {
            throw new Exception(c.getString(R.string.mcp_local_need_linux));
        }
        stop(id);
        String wrapped = "export PATH=\"/root/.local/bin:/usr/local/bin:/usr/bin:/bin:$PATH\"; " + command;
        Process p = Linux.builder(c, "/bin/sh", "-c", wrapped).start();
        p.getOutputStream().close();
        Proc holder = new Proc(p);
        synchronized (McpLocalRunner.class) {
            RUNNING.put(id, holder);
        }
        Thread reader = new Thread(() -> {
            try (BufferedReader r = new BufferedReader(new InputStreamReader(p.getInputStream(), StandardCharsets.UTF_8))) {
                String line;
                while ((line = r.readLine()) != null) holder.append(line);
            } catch (Exception ignored) {
            }
        }, "mcp-local-" + id);
        reader.setDaemon(true);
        reader.start();

        // Wait until the local HTTP endpoint answers tools/list or the process exits
        long deadline = System.currentTimeMillis() + 45_000L;
        Exception lastErr = null;
        while (System.currentTimeMillis() < deadline) {
            try {
                return McpServers.discover(url, null);
            } catch (Exception e) {
                lastErr = e;
            }
            if (!p.isAlive()) {
                String log = holder.tail();
                stop(id);
                throw new Exception("Local server exited early."
                        + (log.isEmpty() ? "" : "\n" + log));
            }
            Thread.sleep(1000L);
        }
        String log = holder.tail();
        String msg = lastErr != null && lastErr.getMessage() != null ? lastErr.getMessage() : "Timed out waiting for " + url;
        throw new Exception(msg + (log.isEmpty() ? "" : "\n" + log));
    }
}
