package com.matrixeater.fbx;

import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.BitSet;

import com.matrixeater.fbx.PreviewRenderer.Mode;
import com.matrixeater.fbx.PreviewRenderer.View;

public final class ViewerTest {
    private static void check(boolean ok, String reason) {
        if (!ok) throw new AssertionError(reason);
    }

    private static int render(FbxScene model, Mode mode, boolean bones, BitSet hidden) {
        var image = new BufferedImage(400,380,BufferedImage.TYPE_INT_RGB);
        new PreviewRenderer().render(model, new View(.42,.22,1,0,0,mode,true,bones,hidden), image);
        return Arrays.hashCode(((DataBufferInt)image.getRaster().getDataBuffer()).getData());
    }

    private static void invalid(Path path) throws IOException {
        try (var ignored = new FbxScene(path)) {
            throw new AssertionError("Expected the reader to reject " + path);
        } catch (IOException expected) {
            check(expected.getMessage() != null, "Missing error description");
        }
    }

    public static void main(String[] args) throws IOException {
        Path folder = Path.of(args[0]);
        Path temp = Files.createTempDirectory("fbx-test-").toRealPath();
        Path copy = temp.resolve("modèle 01.FBX");
        Path child = temp.resolve("models");
        try {
            Files.createDirectory(child);
            Files.copy(folder.resolve("Pyramid.fbx"),copy);
            check(FbxViewer.accepts(copy.toFile()), "Uppercase extension");
            check(!FbxViewer.accepts(temp.resolve("mesh.fbx.mdx").toFile()), "Wrong suffix");
            try (var model = new FbxScene(copy)) {
                check(model.info.triangles()==6, "ASCII pyramid, including one quadrilateral");
                check(model.info.clips().length==0 && model.info.parts().length==1, "Static mesh");
                check(Math.abs(model.bounds.x()-3)<1e-5, "Node translation");
                check(model.pose[4]==-1, "Generated normal on base");
                var hidden = new BitSet();
                int visible = render(model,Mode.TEXTURED,false,hidden);
                hidden.set(0);
                check(visible != render(model,Mode.TEXTURED,false,hidden), "Show/hide mesh");
            }
            check(FbxScene.localTexture(temp,"Z:\\old\\modèle 01.FBX").equals(copy), "Local basename fallback");
            check(FbxScene.localTexture(child,"../modèle 01.FBX")==null, "Outside model folder");
            check(FbxScene.localTexture(child,"//share/external/missing.png")==null, "Ignore network paths");
            Files.writeString(copy,"not a model");
            invalid(copy);
            Files.writeString(copy,"; FBX 7.4.0 project file\nObjects: {\n}\nConnections: {\n}\n");
            invalid(copy);
            Files.write(copy,Arrays.copyOf(Files.readAllBytes(folder.resolve("Scout.fbx")),100));
            invalid(copy);
        } finally {
            Files.deleteIfExists(copy);
            Files.deleteIfExists(child);
            Files.deleteIfExists(temp);
        }

        Path scout = folder.resolve("Scout.fbx");
        byte[] original = Files.readAllBytes(scout);
        try (var model = new FbxScene(scout)) {
            check(model.info.triangles()==34308, "Binary triangle count");
            check(model.info.parts().length==4 && model.info.bones()==4, "Mesh instances and rig");
            check(model.info.textures()==1 && model.info.missing()==0, "Embedded PNG");
            check(model.info.clips().length==1, "Animation count");
            var clip=model.info.clips()[0];
            check(clip.start()>0 && Math.abs(clip.duration()-3)<1e-5, "Nonzero clip offset");
            model.evaluate(clip,0);
            var hidden = new BitSet();
            var first = model.pose.clone();
            int initial=render(model, Mode.TEXTURED,false,hidden);
            check(initial!=render(model,Mode.SOLID,false,hidden), "Solid display");
            check(initial!=render(model,Mode.WIREFRAME,false,hidden), "Wireframe display");
            check(initial!=render(model,Mode.TEXTURED,true,hidden), "Skeleton display");
            model.evaluate(clip,.5);
            double change=0;
            for (int i=0; i<model.info.triangles()*18; i+=6)
                change=Math.max(change,Math.abs(model.pose[i]-first[i]));
            check(change>50 && initial!=render(model,Mode.TEXTURED,false,hidden), "Animated skinning");
            model.evaluate(clip,0);
            check(Arrays.equals(first,model.pose), "Seek back to start");
        }
        check(Arrays.equals(original,Files.readAllBytes(scout)), "FBX must remain unmodified");
        System.out.println("FBX preview checks passed (ASCII, binary, malformed files, skinning, materials, views).");
    }
}
