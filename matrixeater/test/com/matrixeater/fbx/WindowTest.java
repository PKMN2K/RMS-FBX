package com.matrixeater.fbx;

import java.awt.Component;
import java.awt.Container;
import java.awt.Frame;
import java.awt.Graphics2D;
import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;
import javax.swing.AbstractButton;
import javax.swing.JSlider;
import javax.swing.SwingUtilities;

import com.matrixeater.src.MainFrame;

/** Launch the packaged app with the actual RMS entry point on a graphical desktop. */
public final class WindowTest {
    private static FbxViewer viewer;
    private static boolean ready;

    private static Component find(Container parent, String name) {
        for (Component child : parent.getComponents()) {
            if (child instanceof AbstractButton b && name.equals(b.getText())) return child;
            if (child instanceof JSlider && "timeline".equals(name)) return child;
            if (child instanceof Container container) {
                Component result = find(container,name);
                if (result != null) return result;
            }
        }
        return null;
    }

    private static void click(String name) {
        AbstractButton button = (AbstractButton)find(viewer,name);
        if (button == null || !button.isEnabled()) throw new AssertionError("Unavailable control " + name);
        button.doClick(0);
    }

    public static void main(String[] args) throws Exception {
        try {
            MainFrame.main(new String[]{"--fbx",args[0]});
            for (int i=0; i<150 && !ready; i++) {
                Thread.sleep(100);
                SwingUtilities.invokeAndWait(() -> {
                    for (Frame f : Frame.getFrames()) if (f instanceof FbxViewer v) viewer=v;
                    ready = viewer!=null && find(viewer,"Play") instanceof AbstractButton b && b.isEnabled();
                });
            }
            if (!ready) throw new AssertionError("Animated FBX did not load");
            SwingUtilities.invokeAndWait(() -> click("Play"));
            Thread.sleep(700);
            SwingUtilities.invokeAndWait(() -> {
                click("Pause");
                JSlider timeline=(JSlider)find(viewer,"timeline");
                if (timeline.getValue()==0) throw new AssertionError("Playback did not advance");
                timeline.setValue(5000);
                click("Bones"); click("Wireframe"); click("Arm R");
                click("Show all meshes"); click("Textured"); click("Bones"); click("Fit");
            });
            Thread.sleep(1200);
            BufferedImage[] preview = new BufferedImage[1];
            SwingUtilities.invokeAndWait(() -> {
                var pane=viewer.getRootPane();
                preview[0]=new BufferedImage(pane.getWidth(),pane.getHeight(),BufferedImage.TYPE_INT_RGB);
                Graphics2D g=preview[0].createGraphics();
                pane.printAll(g);
                g.dispose();
            });
            BufferedImage image=preview[0];
            int bright=0;
            for (int y=100; y<image.getHeight()-120; y++)
                for (int x=100; x<image.getWidth()-300; x++)
                    if (((image.getRGB(x,y)>>16)&255)>145) bright++;
            if (bright<4000) throw new AssertionError("No lit model in the viewport");
            ImageIO.write(image,"png",new File(args[1]));
            System.out.println("Packaged viewer opened Scout, played and scrubbed the clip, and rendered the rig.");
        } finally {
            SwingUtilities.invokeAndWait(() -> {
                for (Frame frame : Frame.getFrames()) frame.dispose();
            });
        }
    }
}
