package app.buddy.assistant;

import android.app.Activity;
import android.content.Intent;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.widget.Button;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.File;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;

/** What is waiting, rendering and finished. */
public final class WhiteboardQueueActivity extends Activity {
    private final Handler handler = new Handler(Looper.getMainLooper());
    private LinearLayout rows; // the page, or the card being filled
    private String shown = "";
    /** Kept between redraws, so pictures are decoded once and a strip stays where it was scrolled. */
    private final java.util.Map<String, android.view.View> strips = new java.util.HashMap<>();

    private final Runnable refresh = new Runnable() {
        @Override
        public void run() {
            draw();
            handler.postDelayed(this, 1000);
        }
    };

    @Override
    protected void onCreate(Bundle state) {
        super.onCreate(state);
        setTitle("Video queue");
        rows = new LinearLayout(this);
        rows.setOrientation(LinearLayout.VERTICAL);
        int pad = (int) (16 * getResources().getDisplayMetrics().density);
        rows.setPadding(pad, pad, pad, pad);
        ScrollView scroll = new ScrollView(this);
        scroll.setFitsSystemWindows(true);
        scroll.addView(rows);
        setContentView(scroll);
    }

    @Override
    protected void onResume() {
        super.onResume();
        try {
            WhiteboardJobs.kick(this);
        } catch (Exception e) {
            android.util.Log.e("Buddy", "queue resume failed", e);
        }
        refresh.run();
    }

    @Override
    protected void onPause() {
        handler.removeCallbacks(refresh);
        super.onPause();
    }

    private void draw() {
        try {
            JSONArray jobs = WhiteboardJobs.list(this, "");
            File preview = WhiteboardJobs.previewFile(this);
            String now = jobs.toString() + preview.lastModified();
            for (int i = 0; i < jobs.length(); i++) { // redraw when a video's scene pictures arrive
                now += WhiteboardJobs.sceneDir(this, jobs.getJSONObject(i).getString("job_id")).isDirectory();
            }
            if (now.equals(shown)) return;
            shown = now;
            rows.removeAllViews();
            if (jobs.length() == 0) line("No videos yet.");
            boolean active = false;
            // Two passes: what is rendering or waiting first, then what has finished (newest first).
            for (int pass = 0; pass < 2; pass++) {
                int place = 0;
                boolean headed = false;
                // waiting videos in the order they will render
                for (int k = 0; k < jobs.length(); k++) {
                    JSONObject job = jobs.getJSONObject(pass == 0 ? k : jobs.length() - 1 - k);
                    String status = job.getString("status");
                    boolean running = "running".equals(status);
                    boolean waiting = "queued".equals(status);
                    if ((running || waiting) != (pass == 0)) continue;
                    JSONObject result = job.optJSONObject("result");
                    if (!headed) {
                        headed = true;
                        heading(pass == 0 ? "In progress" : "Finished");
                    }
                    LinearLayout page = rows;
                    rows = card();
                    line(job.optString("name"));
                    note(when(job.getString("job_id")));
                    scenes(job.getString("job_id"));
                    if (running) {
                        int percent = job.optInt("percent");
                        progress(percent);
                        int left = job.optInt("minutes_left");
                        note(job.optString("stage") + (percent > 0 ? " · " + percent + "%" : "")
                                + (left > 0 ? " · about " + left + " min left" : ""));
                        if (preview.isFile()) picture(preview);
                    } else if (waiting) {
                        note("Waiting · number " + (++place) + " in line");
                    } else if ("done".equals(status)) {
                        String saved = result == null ? "" : result.optString("savedTo");
                        note(saved.isEmpty() ? "Done" : "Done · saved to " + saved);
                        if (result != null) play(result);
                    } else if ("failed".equals(status)) {
                        note("Failed" + (result == null ? "" : ": " + result.optString("error")));
                    } else {
                        note("Cancelled");
                    }
                    if (running || waiting) {
                        active = true;
                        button("Cancel", job.getString("job_id"));
                    }
                    rows = page;
                }
            }
            if (active) button("Cancel all", "all");
        } catch (Exception e) {
            android.util.Log.e("Buddy", "queue page failed", e);
        }
    }

    /** The video's scenes, each fully drawn, in a row that scrolls sideways. */
    private void scenes(String id) {
        android.view.View strip = strips.get(id);
        if (strip == null) {
            File dir = WhiteboardJobs.sceneDir(this, id);
            if (!dir.isDirectory()) return;
            LinearLayout row = new LinearLayout(this);
            float density = getResources().getDisplayMetrics().density;
            BitmapFactory.Options small = new BitmapFactory.Options();
            String[] files = dir.list(); // smaller pictures for a long video, which has many
            small.inSampleSize = files != null && files.length > 30 ? 8 : 4;
            for (int i = 1; new File(dir, "scene_" + i + ".png").isFile(); i++) {
                android.graphics.Bitmap bitmap = BitmapFactory.decodeFile(
                        new File(dir, "scene_" + i + ".png").getPath(), small);
                if (bitmap == null) continue;
                ImageView view = new ImageView(this);
                view.setImageBitmap(bitmap);
                view.setAdjustViewBounds(true);
                view.setContentDescription("Scene " + i);
                LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                        LinearLayout.LayoutParams.WRAP_CONTENT, (int) (110 * density));
                p.rightMargin = (int) (8 * density);
                row.addView(view, p);
            }
            android.widget.HorizontalScrollView sideways = new android.widget.HorizontalScrollView(this);
            sideways.addView(row);
            strips.put(id, sideways);
            strip = sideways;
        }
        rows.addView(detached(strip));
    }

    /** A kept view must leave its old card before it joins a new one. */
    private static android.view.View detached(android.view.View view) {
        if (view.getParent() != null) ((android.view.ViewGroup) view.getParent()).removeView(view);
        return view;
    }

    private LinearLayout card() {
        float density = getResources().getDisplayMetrics().density;
        android.graphics.drawable.GradientDrawable back = new android.graphics.drawable.GradientDrawable();
        back.setColor(0x22888888); // reads on light and dark
        back.setCornerRadius(12 * density);
        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setBackground(back);
        int pad = (int) (12 * density);
        card.setPadding(pad, 0, pad, pad);
        LinearLayout.LayoutParams p = new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT, LinearLayout.LayoutParams.WRAP_CONTENT);
        p.bottomMargin = pad;
        rows.addView(card, p);
        return card;
    }

    private void heading(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(20);
        t.setPadding(0, 8, 0, 16);
        rows.addView(t);
    }

    /** When the video was queued, from its id ("wb" and the time), so videos with one name can be told apart. */
    private String when(String id) {
        try {
            return android.text.format.DateUtils.formatDateTime(this, Long.parseLong(id.substring(2)),
                    android.text.format.DateUtils.FORMAT_SHOW_DATE | android.text.format.DateUtils.FORMAT_SHOW_TIME
                            | android.text.format.DateUtils.FORMAT_ABBREV_MONTH);
        } catch (RuntimeException e) {
            return "";
        }
    }

    private void line(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(16);
        t.setPadding(0, 24, 0, 8);
        rows.addView(t);
    }

    private void note(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextSize(14);
        t.setPadding(0, 0, 0, 8);
        rows.addView(t);
    }

    private void progress(int percent) {
        ProgressBar bar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        bar.setMax(100);
        bar.setProgress(percent);
        bar.setIndeterminate(percent == 0); // voice and sound have no percentage
        rows.addView(bar, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
    }

    private void picture(File file) {
        android.graphics.Bitmap bitmap = BitmapFactory.decodeFile(file.getPath());
        if (bitmap == null) return;
        ImageView view = new ImageView(this);
        view.setImageBitmap(bitmap);
        view.setAdjustViewBounds(true);
        view.setMaxHeight((int) (320 * getResources().getDisplayMetrics().density));
        view.setContentDescription("Frame being drawn");
        rows.addView(view, new LinearLayout.LayoutParams(LinearLayout.LayoutParams.MATCH_PARENT,
                LinearLayout.LayoutParams.WRAP_CONTENT));
    }

    /** Plays the copy in Movies; a video saved only elsewhere is handed out through FilesProvider. */
    private void play(JSONObject result) {
        String movies = result.optString("moviesUri");
        File file = new File(result.optString("filePath"));
        if (movies.isEmpty() && !file.isFile()) return;
        Button b = new Button(this);
        b.setText("▶  Play video");
        b.setOnClickListener(v -> {
            if (!movies.isEmpty()) {
                open(Uri.parse(movies));
                return;
            }
            b.setEnabled(false);
            new Thread(() -> {
                try {
                    // never follow a link to something that isn't a video
                    File real = file.getCanonicalFile();
                    if (!real.getName().endsWith(".mp4")) throw new java.io.IOException("not a video");
                    File copy = FilesProvider.shareFile(this, real.getName());
                    Files.copy(real.toPath(), copy.toPath(), StandardCopyOption.REPLACE_EXISTING);
                    runOnUiThread(() -> {
                        b.setEnabled(true);
                        open(FilesProvider.shareUri(copy.getName()));
                    });
                } catch (Exception e) {
                    android.util.Log.e("Buddy", "play failed", e);
                    runOnUiThread(() -> {
                        b.setEnabled(true);
                        Toast.makeText(this, "Couldn't open the video.", Toast.LENGTH_SHORT).show();
                    });
                }
            }, "whiteboard-play").start();
        });
        rows.addView(b);
    }

    private void open(Uri video) {
        try {
            startActivity(new Intent(Intent.ACTION_VIEW).setDataAndType(video, "video/mp4")
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION));
        } catch (android.content.ActivityNotFoundException e) {
            Toast.makeText(this, "No app on this phone can play it.", Toast.LENGTH_SHORT).show();
        }
    }

    private void button(String label, String id) {
        Button b = new Button(this);
        b.setText(label);
        b.setOnClickListener(v -> {
            try {
                WhiteboardJobs.cancel(this, id);
            } catch (Exception e) {
                android.util.Log.e("Buddy", "cancel failed", e);
            }
        });
        rows.addView(b);
    }
}
