package com.matrixeater.fbx;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;

/** Package private. Only FbxScene owns the native handle. */
final class NativeFbx {
    private static boolean loaded;

    static synchronized void load() throws IOException {
        if (loaded) return;
        String name = System.mapLibraryName("rmsfbx");
        try (var source = NativeFbx.class.getResourceAsStream("/fbx/" + name)) {
            if (source == null) throw new IOException("This build does not include " + name + " for this platform.");
            Path file = Files.createTempFile("rms-fbx-", "-" + name);
            file.toFile().deleteOnExit();
            Files.copy(source, file, StandardCopyOption.REPLACE_EXISTING);
            System.load(file.toAbsolutePath().toString());
            loaded = true;
        } catch (UnsatisfiedLinkError error) {
            throw new IOException("Could not start the FBX reader. Check that the build matches your CPU and OS.", error);
        }
    }

    static native long open(byte[] path, int[] counts) throws IOException;
    static native void close(long model);
    static native byte[] label(long model, int kind, int index);
    static native byte[] embedded(long model, int texture);
    static native void material(long model, int index, int[] rgbTexture);
    static native void interval(long model, int index, double[] span);
    static native void layout(long model, int[] groups, float[] uv) throws IOException;
    static native void pose(long model, int clip, double time, float[] vertices) throws IOException;
}
