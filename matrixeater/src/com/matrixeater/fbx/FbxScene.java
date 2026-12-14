package com.matrixeater.fbx;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.InvalidPathException;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;

import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;

/** One FBX scene and a reusable pose buffer, confined to the viewer's render thread. */
final class FbxScene implements AutoCloseable {
    record Clip(String name, double start, double duration, int index) {
        @Override public String toString() { return name; }
    }
    record MapImage(int width, int height, int[] pixels) {}
    record Material(int color, MapImage texture) {}
    record Info(Path path, int triangles, String[] parts, int bones, int materials,
                int textures, int missing, Clip[] clips) {}
    record Bounds(double x, double y, double z, double radius, double floor) {}

    private long handle;
    final Info info;
    final Material[] materials;
    final int[] groups;    // Part, material pairs. One pair per triangle.
    final float[] uv;
    final float[] pose;    // xyz + normal per corner, then two xyz positions per bone.
    final Bounds bounds;
    private int currentClip = Integer.MIN_VALUE;
    private double currentTime;
    private long imageBudget = 48L * 1024 * 1024; // pixels across all maps

    FbxScene(Path file) throws IOException {
        Path path = file.toRealPath();
        if (!Files.isRegularFile(path)) throw new IOException("Select a regular FBX file.");
        NativeFbx.load();
        int[] counts = new int[5];
        handle = NativeFbx.open(path.toString().getBytes(StandardCharsets.UTF_8), counts);
        boolean ready = false;
        try {
            int triangles = counts[0], bones = counts[2];
            groups = new int[triangles * 2];
            uv = new float[triangles * 6];
            pose = new float[triangles * 18 + bones * 6];
            NativeFbx.layout(handle, groups, uv);
            String[] parts = new String[counts[1]];
            for (int i = 0; i < parts.length; i++) parts[i] = label(0, i, "Mesh " + (i + 1));

            var clips = new java.util.ArrayList<Clip>();
            for (int i = 0; i < counts[4]; i++) {
                double[] times = new double[2];
                NativeFbx.interval(handle, i, times);
                double duration = times[1] - times[0];
                if (Double.isFinite(duration) && duration > 0)
                    clips.add(new Clip(label(1, i, "Take " + (i + 1)), times[0], duration, i));
            }

            Map<Integer, Optional<MapImage>> maps = new HashMap<>();
            materials = new Material[counts[3]];
            for (int i = 0; i < materials.length; i++) {
                int[] data = new int[2];
                NativeFbx.material(handle, i, data);
                MapImage tex = data[1] < 0 ? null : maps.computeIfAbsent(data[1],
                    id -> Optional.ofNullable(texture(path, id))).orElse(null);
                materials[i] = new Material(data[0], tex);
            }
            int missing = (int)maps.values().stream().filter(Optional::isEmpty).count();
            info = new Info(path, triangles, parts, bones, materials.length, maps.size() - missing,
                missing, clips.toArray(Clip[]::new));
            evaluate(null, 0);
            bounds = measure();
            ready = true;
        } finally {
            if (!ready) close();
        }
    }

    private String label(int kind, int id, String fallback) {
        byte[] name = NativeFbx.label(handle, kind, id);
        if (name == null) return fallback;
        String result = new String(name, StandardCharsets.UTF_8).strip();
        return result.isEmpty() ? fallback : result;
    }

    void evaluate(Clip clip, double progress) throws IOException {
        if (handle == 0) throw new IOException("The FBX scene is closed.");
        int index = clip == null ? -1 : clip.index();
        double time = clip == null ? 0 : clip.start() + Math.max(0, Math.min(1, progress)) * clip.duration();
        if (index == currentClip && time == currentTime) return;
        NativeFbx.pose(handle, index, time, pose);
        currentClip = index;
        currentTime = time;
    }

    private Bounds measure() throws IOException {
        double[] min = {Double.MAX_VALUE, Double.MAX_VALUE, Double.MAX_VALUE};
        double[] max = {-Double.MAX_VALUE, -Double.MAX_VALUE, -Double.MAX_VALUE};
        int end = info.triangles() * 18;
        for (int v = 0; v < end; v += 6) {
            for (int d = 0; d < 3; d++) {
                float p = pose[v + d];
                if (!Float.isFinite(p)) throw new IOException("Non-finite FBX vertex coordinates.");
                min[d] = Math.min(min[d], p);
                max[d] = Math.max(max[d], p);
            }
        }
        double x = (min[0]+max[0])/2, y = (min[1]+max[1])/2, z = (min[2]+max[2])/2, r2 = 0;
        for (int v = 0; v < end; v += 6) {
            double dx = pose[v]-x, dy = pose[v+1]-y, dz = pose[v+2]-z;
            r2 = Math.max(r2, dx*dx + dy*dy + dz*dz);
        }
        if (!(r2 > 0)) throw new IOException("All vertices are at the same position.");
        return new Bounds(x, y, z, Math.sqrt(r2), min[1]);
    }

    // FBX exports often contain the author's absolute path. Resolve only local siblings
    // or subfolders of the actual FBX, even for references containing symlinks.
    static Path localTexture(Path parent, String reference) {
        String ref = reference.replace('\\', '/');
        String leaf = ref.substring(ref.lastIndexOf('/') + 1);
        if (leaf.isBlank() || leaf.contains(":")) return null;
        for (String candidate : new String[]{ref, leaf, "textures/" + leaf, "Textures/" + leaf}) {
            if (candidate.startsWith("/") || candidate.contains(":")) continue;
            try {
                Path path = parent.resolve(candidate).normalize();
                if (!path.startsWith(parent)) continue;
                path = path.toRealPath();
                if (path.startsWith(parent) && Files.isRegularFile(path) && Files.size(path) <= 64L * 1024 * 1024)
                    return path;
            } catch (IOException | InvalidPathException ignored) {
                // Try the next local location.
            }
        }
        return null;
    }

    private MapImage texture(Path file, int id) {
        if (imageBudget <= 0) return null;
        byte[] bytes = NativeFbx.embedded(handle, id);
        if (bytes != null) {
            MapImage result = decode(new ByteArrayInputStream(bytes));
            if (result != null) return result;
        }
        Path local = localTexture(file.getParent(), label(2, id, ""));
        if (local == null) return null;
        try {
            return decode(Files.newInputStream(local));
        } catch (IOException ignored) { return null; }
    }

    private MapImage decode(InputStream stream) {
        try (stream; var input = new MemoryCacheImageInputStream(stream)) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) return null;
            var reader = readers.next();
            try {
                reader.setInput(input, true, true);
                int w = reader.getWidth(0), h = reader.getHeight(0);
                if (w <= 0 || h <= 0 || (long)w*h > 8192L*8192) return null;
                int step = Math.max(1, (Math.max(w,h) + 2047) / 2048);
                if ((long)((w+step-1)/step) * ((h+step-1)/step) > imageBudget) return null;
                var options = reader.getDefaultReadParam();
                options.setSourceSubsampling(step, step, 0, 0);
                var image = reader.read(0, options);
                w = image.getWidth(); h = image.getHeight();
                imageBudget -= (long)w*h;
                return new MapImage(w, h, image.getRGB(0, 0, w, h, null, 0, w));
            } finally { reader.dispose(); }
        } catch (IOException | RuntimeException ignored) {
            // An unsupported or damaged image should not prevent geometry preview.
            return null;
        }
    }

    @Override public void close() {
        if (handle != 0) NativeFbx.close(handle);
        handle = 0;
    }
}
