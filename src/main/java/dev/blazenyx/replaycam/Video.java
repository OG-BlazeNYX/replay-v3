package dev.blazenyx.replaycam;

import com.mojang.blaze3d.platform.NativeImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.function.Consumer;
import org.jcodec.api.SequenceEncoder;
import org.jcodec.common.io.NIOUtils;
import org.jcodec.common.io.SeekableByteChannel;
import org.jcodec.common.model.ColorSpace;
import org.jcodec.common.model.Picture;
import org.jcodec.common.model.Rational;

/** Writes frames straight into an MP4. No PNG files, no java.awt, no external programs. */
public final class Video {
    private final ExecutorService worker = Executors.newSingleThreadExecutor();
    private final Path file;
    private final int fps;
    private SeekableByteChannel channel;
    private SequenceEncoder encoder;
    private int written;

    public Video(Path file, int fps) {
        this.file = file;
        this.fps = fps;
    }

    /** Copies the pixels, closes the image, then encodes on the worker thread. */
    public void add(NativeImage image, Runnable done, Consumer<Throwable> failed) {
        Picture picture;
        try (image) {
            // H.264 needs even dimensions.
            int w = image.getWidth() & ~1, h = image.getHeight() & ~1;
            picture = Picture.create(w, h, ColorSpace.RGB);
            byte[] data = picture.getPlaneData(0);
            for (int y = 0, i = 0; y < h; y++) {
                for (int x = 0; x < w; x++) {
                    int argb = image.getPixel(x, y);
                    data[i++] = (byte) (((argb >> 16) & 255) - 128);
                    data[i++] = (byte) (((argb >> 8) & 255) - 128);
                    data[i++] = (byte) ((argb & 255) - 128);
                }
            }
        } catch (Throwable t) {
            failed.accept(t);
            return;
        }
        worker.execute(() -> {
            try {
                if (encoder == null) {
                    channel = NIOUtils.writableChannel(new File(file.toString()));
                    encoder = SequenceEncoder.createWithFps(channel, Rational.R(fps, 1));
                }
                encoder.encodeNativeFrame(picture);
                written++;
                done.run();
            } catch (Throwable t) {
                failed.accept(t);
            }
        });
    }

    public void finish(Consumer<String> report) {
        worker.execute(() -> {
            String result;
            try {
                if (written == 0) {
                    result = "No frames were recorded, so no video was made.";
                } else {
                    encoder.finish();
                    result = "Video saved: " + file;
                }
            } catch (IOException | RuntimeException e) {
                e.printStackTrace();
                result = "The video could not be finished: " + e.getMessage();
            } finally {
                if (channel != null) NIOUtils.closeQuietly(channel);
            }
            report.accept(result);
        });
        worker.shutdown();
    }
}
