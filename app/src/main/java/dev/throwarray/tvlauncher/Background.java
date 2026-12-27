package dev.throwarray.tvlauncher;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.SurfaceTexture;
import android.media.MediaPlayer;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.widget.FrameLayout;
import android.widget.ImageView;

import java.io.File;

/** Full-screen launcher background: default / solid colour / image / looping muted video, with a dim scrim. */
final class Background extends FrameLayout implements TextureView.SurfaceTextureListener {
    private final ImageView image;
    private final TextureView texture;
    private final View scrim;
    private final Handler main = new Handler(Looper.getMainLooper());

    private MediaPlayer mp;
    private Surface surface;
    private SurfaceTexture surfaceTexture;
    private boolean surfaceReady, started;
    private File video;
    private int vw, vh;
    private int applyId;
    private int picture;        // median colour of the picture (0 = none)
    private int solid = UI.BG;  // solid colour (or the default) when there is no picture
    private float dimF;
    private String sampleOf;
    Runnable onSample;          // Auto colours need repainting

    Background(Context c) {
        super(c);
        setBackgroundColor(UI.BG);
        image = new ImageView(c);
        image.setScaleType(ImageView.ScaleType.CENTER_CROP);
        image.setVisibility(GONE);
        texture = new TextureView(c);
        texture.setSurfaceTextureListener(this);
        texture.setVisibility(GONE);
        scrim = new View(c);
        scrim.setBackgroundColor(Color.BLACK);
        scrim.setAlpha(0f);
        addView(image, new LayoutParams(-1, -1));
        addView(texture, new LayoutParams(-1, -1));
        addView(scrim, new LayoutParams(-1, -1));
    }

    void apply(Store st) {
        final int id = ++applyId;
        String key = st.bgType + ":" + st.bgFile;
        if (!key.equals(sampleOf)) picture = 0;
        sampleOf = key;
        solid = st.bgType == 1 ? st.bgColor : UI.BG;
        dimF = st.bgType >= 2 ? st.bgDim / 100f : 0f;
        stopVideo();
        video = null;
        image.setImageDrawable(null);
        image.setVisibility(GONE);
        texture.setVisibility(GONE);
        scrim.setAlpha(st.bgType >= 2 ? st.bgDim / 100f : 0f);
        File f = st.bgFile == null ? null : new File(getContext().getFilesDir(), st.bgFile);
        if (st.bgType == 1) {
            setBackgroundColor(st.bgColor);
        } else if (st.bgType == 2 && f != null && f.exists()) {
            setBackgroundColor(UI.BG);
            final File file = f;
            final DisplayMetrics dm = getResources().getDisplayMetrics();
            new Thread(new Runnable() {
                @Override public void run() {
                    final Bitmap b = decode(file, dm.widthPixels, dm.heightPixels);
                    final Bitmap small = decode(file, 96, 54);
                    final int middle = small == null ? 0 : median(small, 1f - dimF);
                    if (small != null) small.recycle();
                    main.post(new Runnable() {
                        @Override public void run() {
                            if (id != applyId) return;
                            picture = middle;
                            if (onSample != null) onSample.run();
                            if (b == null) return;
                            image.setImageBitmap(b);
                            image.setVisibility(VISIBLE);
                        }
                    });
                }
            }).start();
        } else if (st.bgType == 3 && f != null && f.exists()) {
            setBackgroundColor(Color.BLACK);
            video = f;
            texture.setVisibility(VISIBLE);
            if (started && surfaceReady) startVideo();
        } else {
            setBackgroundColor(UI.BG);
        }
    }

    static Bitmap decode(File f, int w, int h) {
        try {
            BitmapFactory.Options o = new BitmapFactory.Options();
            o.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(f.getAbsolutePath(), o);
            if (o.outWidth <= 0) return null;
            int sample = 1;
            while (o.outWidth / (sample * 2) >= w && o.outHeight / (sample * 2) >= h) sample *= 2;
            o.inJustDecodeBounds = false;
            o.inSampleSize = sample;
            if (w > 600) o.inPreferredConfig = Bitmap.Config.RGB_565; // large pictures: half the memory
            return BitmapFactory.decodeFile(f.getAbsolutePath(), o);
        } catch (Throwable t) {
            return null;
        }
    }

    /** One colour for the whole background: its median when there's a picture (dimmed like it), else the solid colour. */
    int colour() {
        return picture != 0 ? picture : solid;
    }

    private static int median(Bitmap b, float keep) {
        int[] px = new int[b.getWidth() * b.getHeight()];
        b.getPixels(px, 0, b.getWidth(), 0, 0, b.getWidth(), b.getHeight());
        int out = 0xFF000000;
        int[] one = new int[px.length];
        for (int shift = 16; shift >= 0; shift -= 8) {
            for (int i = 0; i < px.length; i++) one[i] = (px[i] >> shift) & 0xFF;
            java.util.Arrays.sort(one);
            out |= (int) (one[one.length / 2] * keep) << shift;
        }
        return out;
    }

    /** Lets go of the decoded picture; apply() loads it again. */
    void release() {
        image.setImageDrawable(null);
    }

    void onStart() {
        started = true;
        if (video != null && surfaceReady) startVideo();
    }

    void onStop() {
        started = false;
        stopVideo();
    }

    private void startVideo() {
        stopVideo();
        if (video == null || surfaceTexture == null) return;
        try {
            surface = new Surface(surfaceTexture);
            mp = new MediaPlayer();
            mp.setDataSource(video.getAbsolutePath());
            mp.setSurface(surface);
            mp.setLooping(true);
            mp.setVolume(0f, 0f);
            mp.setOnVideoSizeChangedListener(new MediaPlayer.OnVideoSizeChangedListener() {
                @Override public void onVideoSizeChanged(MediaPlayer m, int w, int h) {
                    vw = w;
                    vh = h;
                    fit();
                }
            });
            mp.setOnPreparedListener(new MediaPlayer.OnPreparedListener() {
                @Override public void onPrepared(MediaPlayer m) {
                    m.start();
                }
            });
            mp.setOnErrorListener(new MediaPlayer.OnErrorListener() {
                @Override public boolean onError(MediaPlayer m, int what, int extra) {
                    stopVideo();
                    return true;
                }
            });
            mp.prepareAsync();
        } catch (Exception e) {
            stopVideo();
        }
    }

    private void stopVideo() {
        if (mp != null) {
            try {
                mp.release();
            } catch (Exception ignored) {
            }
            mp = null;
        }
        if (surface != null) {
            surface.release();
            surface = null;
        }
    }

    /** Scale the (stretched-by-default) texture so the video covers the screen without distortion. */
    private void fit() {
        int w = texture.getWidth(), h = texture.getHeight();
        if (vw <= 0 || vh <= 0 || w <= 0 || h <= 0) return;
        float videoAspect = (float) vw / vh, viewAspect = (float) w / h;
        float sx = 1f, sy = 1f;
        if (videoAspect > viewAspect) sx = videoAspect / viewAspect;
        else sy = viewAspect / videoAspect;
        Matrix m = new Matrix();
        m.setScale(sx, sy, w / 2f, h / 2f);
        texture.setTransform(m);
    }

    @Override public void onSurfaceTextureAvailable(SurfaceTexture st, int w, int h) {
        surfaceTexture = st;
        surfaceReady = true;
        if (started && video != null) startVideo();
    }

    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture st, int w, int h) {
        fit();
    }

    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture st) {
        surfaceReady = false;
        surfaceTexture = null;
        stopVideo();
        return true;
    }

    @Override public void onSurfaceTextureUpdated(SurfaceTexture st) {
    }
}
