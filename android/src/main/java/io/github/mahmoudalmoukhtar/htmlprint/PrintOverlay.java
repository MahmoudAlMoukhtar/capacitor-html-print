package io.github.mahmoudalmoukhtar.htmlprint;

import android.content.Context;
import android.content.res.ColorStateList;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.ImageDecoder;
import android.graphics.drawable.Animatable;
import android.graphics.drawable.BitmapDrawable;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.ProgressBar;
import androidx.annotation.Nullable;
import java.io.IOException;
import java.io.InputStream;

/**
 * Covers the app while the content loads: the loader image (or a spinner) on a backdrop. It takes
 * every tap from the start and fades in after a short delay, so a fast print never flashes it.
 */
final class PrintOverlay {

    /** Where Capacitor keeps the web app inside the APK's assets. */
    private static final String WEB_ASSETS = "public/";
    private static final long FADE_IN_DELAY_MS = 300;

    private final View view;

    @Nullable
    private final Animatable animation;

    private PrintOverlay(View view, @Nullable Animatable animation) {
        this.view = view;
        this.animation = animation;
    }

    static PrintOverlay show(Context context, ViewGroup host, PrintSettings settings) {
        FrameLayout overlay = new FrameLayout(context);
        overlay.setClickable(true);
        overlay.setFocusable(true);
        overlay.setAlpha(0f);
        overlay.setBackgroundColor(settings.backdropColor);

        int size = Math.round(settings.loaderSize * context.getResources().getDisplayMetrics().density);
        Drawable image = settings.loaderImage == null ? null : loadImage(context, settings.loaderImage, size);
        Animatable animation = null;
        if (image != null) {
            ImageView imageView = new ImageView(context);
            imageView.setImageDrawable(image);
            imageView.setScaleType(ImageView.ScaleType.FIT_CENTER);
            overlay.addView(imageView, new FrameLayout.LayoutParams(size, size, Gravity.CENTER));
            if (image instanceof Animatable) {
                animation = (Animatable) image;
                animation.start();
            }
        } else {
            ProgressBar spinner = new ProgressBar(context);
            spinner.setIndeterminate(true);
            spinner.setIndeterminateTintList(ColorStateList.valueOf(Color.WHITE));
            overlay.addView(
                spinner,
                new FrameLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER)
            );
        }

        host.addView(overlay, new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        overlay.animate().alpha(1f).setStartDelay(FADE_IN_DELAY_MS).setDuration(200).start();
        return new PrintOverlay(overlay, animation);
    }

    void hide() {
        if (animation != null) {
            animation.stop();
        }
        view.animate().cancel();
        ViewGroup parent = (ViewGroup) view.getParent();
        if (parent != null) {
            parent.removeView(view);
        }
    }

    /**
     * The image from the web assets, decoded at the size it shows at (an animation scaled while it
     * draws is not smoothed). Animated GIFs play on Android 9+; Android 8 and older show the first
     * frame. Null when the file cannot be read.
     */
    @Nullable
    private static Drawable loadImage(Context context, String path, int size) {
        String asset = WEB_ASSETS + path;
        try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                return ImageDecoder.decodeDrawable(ImageDecoder.createSource(context.getAssets(), asset), (decoder, info, source) -> {
                    int width = info.getSize().getWidth();
                    int height = info.getSize().getHeight();
                    float scale = (float) size / Math.max(width, height);
                    decoder.setTargetSize(Math.max(1, Math.round(width * scale)), Math.max(1, Math.round(height * scale)));
                });
            }
            try (InputStream in = context.getAssets().open(asset)) {
                Bitmap frame = BitmapFactory.decodeStream(in);
                return frame == null ? null : new BitmapDrawable(context.getResources(), frame);
            }
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }
}
