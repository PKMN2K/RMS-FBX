package com.matrixeater.fbx;

import static com.matrixeater.fbx.ViewerStyle.*;

import java.awt.*;
import java.awt.datatransfer.DataFlavor;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.BitSet;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.filechooser.FileNameExtensionFilter;

import com.matrixeater.fbx.FbxScene.Clip;
import com.matrixeater.fbx.FbxScene.Info;
import com.matrixeater.fbx.PreviewRenderer.Mode;
import com.matrixeater.fbx.PreviewRenderer.View;

/** A read-only window. Neither preview nor playback replaces the active RMS document. */
public final class FbxViewer extends JFrame {
    public static boolean accepts(File file) {
        return file != null && file.getName().toLowerCase(Locale.ROOT).endsWith(".fbx");
    }

    public static void open(File file) {
        if (!SwingUtilities.isEventDispatchThread()) {
            SwingUtilities.invokeLater(() -> open(file));
            return;
        }
        FbxViewer viewer = new FbxViewer();
        viewer.setVisible(true);
        if (file != null) viewer.load(file.toPath());
    }

    public static void main(String[] args) {
        if (args.length == 0) open(null);
        for (String arg : args) open(new File(arg));
    }

    private static final String TITLE = "Retera Model Studio  /  FBX Viewer";
    private final ExecutorService worker = Executors.newSingleThreadExecutor(task -> {
        Thread thread = new Thread(task, "RMS FBX preview");
        thread.setDaemon(true);
        return thread;
    });
    // Scene and rasterizer are only used on the single worker. UI state is confined to the EDT.
    private final PreviewRenderer renderer = new PreviewRenderer();
    private FbxScene scene;
    private Info info;
    private final JPanel canvas = new JPanel(new GridBagLayout()) {
        @Override protected void paintComponent(Graphics g) {
            super.paintComponent(g);
            if (front != null) g.drawImage(front,0,0,null);
        }
    };
    private final JPanel sidebar = panel(new BorderLayout(), PANEL);
    private final JLabel status = label("", 13, MUTED, false);
    private final JLabel clock = label("", 12, TEXT, false);
    private final JToggleButton grid = toggle("Grid", true, this::redraw);
    private final JToggleButton bones = toggle("Bones", false, this::redraw);
    private final JButton play = button("Play", true, this::playPause);
    private final JButton speed = button("1×", false, this::changeSpeed);
    private final JComboBox<Object> clips = selector();
    private final JSlider position = timeline();
    private final Timer timer = new Timer(33, event -> tick());
    private final BitSet hidden = new BitSet();
    private final JPanel welcome = panel(new GridLayout(0,1,0,9), BAR);
    private Mode mode = Mode.TEXTURED;
    private Clip clip;
    private double progress, rate = 1.0;
    private long last;
    private boolean updating, loading, rendering, pending, closed;
    private BufferedImage front, spare;
    private double yaw = 0.56, pitch = 0.25, zoom = 1, panX, panY;

    private FbxViewer() {
        super(TITLE);
        setIconImage(icon());
        setDefaultCloseOperation(DISPOSE_ON_CLOSE);
        setMinimumSize(new Dimension(850,540));
        setSize(1150,760);
        setLocationRelativeTo(null);
        canvas.setBackground(BAR);
        sidebar.setPreferredSize(new Dimension(232,0));
        sidebar.setVisible(false);
        add(toolbar(),BorderLayout.NORTH);
        add(sidebar,BorderLayout.EAST);
        add(canvas,BorderLayout.CENTER);
        add(transport(),BorderLayout.SOUTH);
        welcome.add(label("Drop an FBX model here", 21, TEXT, true));
        welcome.add(button("Browse files…", true, this::choose));
        Path example = Path.of("samples", "Scout.fbx");
        if (Files.isRegularFile(example))
            welcome.add(button("Open animated example", false, () -> load(example)));
        canvas.add(welcome);
        bones.setEnabled(false);
        clips.setEnabled(false);
        setPlayback(null);
        gestures();
        feedback("Drag to orbit     •     Right-drag to pan     •     Scroll to zoom     •     F to fit");
        addWindowListener(new WindowAdapter() {
            @Override public void windowClosed(WindowEvent e) {
                closed = true;
                timer.stop();
                worker.execute(() -> { if (scene != null) scene.close(); });
                worker.shutdown();
            }
        });
    }

    private JPanel toolbar() {
        JPanel row = panel(new BorderLayout(16,0), BAR);
        row.setBorder(new EmptyBorder(10,16,10,16));
        JLabel brand = label("  RMS   /   FBX", 15, TEXT, true);
        brand.setIcon(new ImageIcon(icon().getScaledInstance(26,26,Image.SCALE_SMOOTH)));
        row.add(brand,BorderLayout.WEST);
        JPanel middle = panel(new FlowLayout(FlowLayout.LEFT,5,0), BAR);
        middle.add(button("Open FBX…",true,this::choose));
        middle.add(Box.createHorizontalStrut(10));
        ButtonGroup modes = new ButtonGroup();
        for (Mode choice : Mode.values()) {
            String title = switch (choice) {
                case TEXTURED -> "Textured";
                case SOLID -> "Solid";
                case WIREFRAME -> "Wireframe";
            };
            var option = toggle(title, choice == mode, () -> { mode=choice; redraw(); });
            modes.add(option);
            middle.add(option);
        }
        row.add(middle,BorderLayout.CENTER);
        JPanel right = panel(new FlowLayout(FlowLayout.RIGHT,6,0), BAR);
        right.add(grid); right.add(bones); right.add(button("Fit", false, this::fit));
        row.add(right,BorderLayout.EAST);
        return row;
    }

    private JPanel transport() {
        var bottom = panel(new BorderLayout(0,10), BAR);
        bottom.setBorder(new EmptyBorder(12,16,10,16));
        var row = panel(new BorderLayout(14,0), BAR);
        var left = panel(new FlowLayout(FlowLayout.LEFT,6,0), BAR);
        play.setPreferredSize(new Dimension(76,32));
        left.add(play); left.add(clips);
        row.add(left,BorderLayout.WEST);
        row.add(position,BorderLayout.CENTER);
        var right = panel(new FlowLayout(FlowLayout.RIGHT,14,0), BAR);
        speed.setPreferredSize(new Dimension(65,32));
        right.add(clock); right.add(speed);
        row.add(right,BorderLayout.EAST);
        bottom.add(row,BorderLayout.CENTER);
        bottom.add(status,BorderLayout.SOUTH);
        clips.addActionListener(e -> {
            if (!updating) {
                setPlayback(clips.getSelectedItem() instanceof Clip c ? c : null);
                redraw();
            }
        });
        position.addChangeListener(e -> {
            if (!updating && clip != null) {
                pause();
                progress = position.getValue()/10000.0;
                showTime();
                redraw();
            }
        });
        return bottom;
    }

    private void showInfo(Info data) {
        sidebar.removeAll();
        sidebar.setBorder(new EmptyBorder(18,16,12,16));
        JPanel details = panel(new GridLayout(0,1,0,8), PANEL);
        details.add(label("MODEL", 11, ACCENT, true));
        JLabel filename = label(data.path().getFileName().toString(), 17, TEXT, true);
        filename.setToolTipText(data.path().toString());
        details.add(filename);
        details.add(Box.createVerticalStrut(6));
        details.add(stat("Triangles",data.triangles()));
        details.add(stat("Materials",data.materials()));
        details.add(stat("Textures",data.textures()));
        if (data.missing() > 0)
            details.add(label(data.missing() + " unavailable texture(s)", 12, new Color(0xffbe79), false));
        details.add(stat("Bones",data.bones()));
        details.add(stat("Animations",data.clips().length));
        details.add(Box.createVerticalStrut(6));
        details.add(label("MESHES   /   " + data.parts().length, 11, ACCENT, true));
        details.setBorder(new EmptyBorder(0,0,12,0));
        sidebar.add(details, BorderLayout.NORTH);
        hidden.clear();
        JPanel list = panel(new GridLayout(0,1,0,3), PANEL);
        for (int i = 0; i < data.parts().length; i++) {
            int index = i;
            JCheckBox show = new JCheckBox();
            show.putClientProperty("html.disable", Boolean.TRUE);
            show.setText(data.parts()[i]);
            show.setSelected(true);
            show.setForeground(TEXT);
            show.setFont(BASE);
            show.setBackground(PANEL);
            show.addActionListener(e -> { hidden.set(index, !show.isSelected()); redraw(); });
            list.add(show);
        }
        JPanel holder = panel(new BorderLayout(), PANEL);
        holder.add(list,BorderLayout.NORTH);
        JScrollPane scroll = new JScrollPane(holder);
        scroll.setBorder(null);
        scroll.getVerticalScrollBar().setUnitIncrement(24);
        sidebar.add(scroll, BorderLayout.CENTER);
        sidebar.add(button("Show all meshes", false, () -> {
            hidden.clear();
            for (Component child : list.getComponents()) ((JCheckBox)child).setSelected(true);
            redraw();
        }), BorderLayout.SOUTH);
        sidebar.setVisible(true);
        sidebar.revalidate();
        sidebar.repaint();
        bones.setEnabled(data.bones()>0);
        bones.setSelected(false);
        updating = true;
        clips.removeAllItems();
        clips.addItem("Default pose");
        for (Clip c : data.clips()) clips.addItem(c);
        clips.setSelectedIndex(data.clips().length > 0 ? 1 : 0);
        clips.setEnabled(data.clips().length > 0);
        updating = false;
        setPlayback(data.clips().length > 0 ? data.clips()[0] : null);
    }

    private JPanel stat(String key, int value) {
        var row = panel(new BorderLayout(), PANEL);
        row.add(label(key,13,MUTED,false), BorderLayout.WEST);
        row.add(label(String.format(Locale.US,"%,d",value),13,TEXT,true), BorderLayout.EAST);
        return row;
    }

    private void gestures() {
        MouseAdapter mouse = new MouseAdapter() {
            int x,y;
            boolean move;
            @Override public void mousePressed(MouseEvent e) {
                x=e.getX(); y=e.getY();
                move = !SwingUtilities.isLeftMouseButton(e) || e.isShiftDown();
                canvas.requestFocusInWindow();
            }
            @Override public void mouseDragged(MouseEvent e) {
                int dx=e.getX()-x, dy=e.getY()-y;
                x=e.getX(); y=e.getY();
                if (move) { panX+=dx; panY+=dy; }
                else {
                    yaw -= dx * 0.009;
                    pitch = Math.max(-1.56,Math.min(1.56,pitch+dy*0.009));
                }
                redraw();
            }
            @Override public void mouseWheelMoved(MouseWheelEvent e) {
                double old=zoom;
                zoom=Math.max(.05,Math.min(40,zoom*Math.pow(1.12,-e.getPreciseWheelRotation())));
                panX += (e.getX()-canvas.getWidth()/2.0-panX)*(1-zoom/old);
                panY += (e.getY()-canvas.getHeight()/2.0-panY)*(1-zoom/old);
                redraw();
            }
            @Override public void mouseClicked(MouseEvent e) { if (e.getClickCount()==2) fit(); }
        };
        canvas.setFocusable(true);
        canvas.addMouseListener(mouse);
        canvas.addMouseMotionListener(mouse);
        canvas.addMouseWheelListener(mouse);
        canvas.addComponentListener(new ComponentAdapter() {
            @Override public void componentResized(ComponentEvent e) { redraw(); }
        });
        bind("F",this::fit);
        bind("SPACE",this::playPause);
        bind("control O",this::choose);
        setTransferHandler(new TransferHandler() {
            @Override public boolean canImport(TransferSupport drop) {
                return drop.isDataFlavorSupported(DataFlavor.javaFileListFlavor);
            }
            @Override public boolean importData(TransferSupport drop) {
                if (!canImport(drop)) return false;
                try {
                    var items = (List<?>)drop.getTransferable().getTransferData(DataFlavor.javaFileListFlavor);
                    for (Object item : items) {
                        if (item instanceof File file && accepts(file)) {
                            load(file.toPath());
                            return true;
                        }
                    }
                    feedback("Choose a file ending in .fbx.");
                } catch (Exception e) { feedback(e.getMessage()); }
                return false;
            }
        });
    }

    private void bind(String key, Runnable action) {
        getRootPane().registerKeyboardAction(e -> action.run(), KeyStroke.getKeyStroke(key),
            JComponent.WHEN_IN_FOCUSED_WINDOW);
    }
    private void fit() {
        yaw=0.56; pitch=0.25; zoom=1; panX=panY=0;
        redraw();
    }
    private void choose() {
        if (loading) return;
        var dialog = new JFileChooser(info == null ? null : info.path().getParent().toFile());
        dialog.setAcceptAllFileFilterUsed(false);
        dialog.setFileFilter(new FileNameExtensionFilter("FBX models (*.fbx)", "fbx"));
        if (dialog.showOpenDialog(this) == JFileChooser.APPROVE_OPTION)
            load(dialog.getSelectedFile().toPath());
    }

    private void load(Path file) {
        if (closed || loading) return;
        if (!accepts(file.toFile())) { feedback("Choose a file ending in .fbx."); return; }
        loading = true;
        pause();
        feedback("Loading " + file.getFileName() + "…");
        worker.execute(() -> {
            try {
                FbxScene next = new FbxScene(file);
                if (scene != null) scene.close();
                scene = next;
                SwingUtilities.invokeLater(() -> {
                    if (closed) return;
                    loading = false;
                    info = next.info;
                    welcome.setVisible(false);
                    setTitle(file.getFileName() + "   —   " + TITLE);
                    showInfo(info);
                    feedback("Drag to orbit     •     Right-drag to pan     •     Scroll to zoom     •     F to fit");
                    canvas.requestFocusInWindow();
                    fit();
                });
            } catch (IOException | RuntimeException | LinkageError | OutOfMemoryError problem) {
                SwingUtilities.invokeLater(() -> {
                    if (closed) return;
                    loading = false;
                    feedback("Could not open " + file.getFileName() + " — " + problem.getMessage());
                    redraw();
                });
            }
        });
    }

    // Never queue an unbounded stream of poses when playback outpaces the renderer.
    private void redraw() {
        if (closed || loading || info == null) return;
        if (rendering) { pending=true; return; }
        int width=canvas.getWidth(), height=canvas.getHeight();
        if (width < 1 || height < 1) return;
        rendering = true;
        pending = false;
        View view = new View(yaw,pitch,zoom,panX,panY,mode,grid.isSelected(),bones.isSelected(),(BitSet)hidden.clone());
        Clip take=clip;
        double time=progress;
        BufferedImage available=spare;
        worker.execute(() -> {
            try {
                BufferedImage frame = available != null && available.getWidth()==width && available.getHeight()==height ?
                    available : new BufferedImage(width,height,BufferedImage.TYPE_INT_RGB);
                scene.evaluate(take,time);
                renderer.render(scene,view,frame);
                SwingUtilities.invokeLater(() -> {
                    if (closed) return;
                    spare = front;
                    front = frame;
                    rendering = false;
                    canvas.repaint();
                    if (pending) redraw();
                });
            } catch (IOException | RuntimeException | OutOfMemoryError problem) {
                SwingUtilities.invokeLater(() -> {
                    pause();
                    rendering=false;
                    feedback("Could not render this pose — " + problem.getMessage());
                });
            }
        });
    }

    private void feedback(String message) {
        status.setText(message);
        status.setToolTipText(message);
    }
    private void setPlayback(Clip c) {
        pause();
        clip=c;
        progress=0;
        play.setEnabled(c!=null);
        speed.setEnabled(c!=null);
        position.setEnabled(c!=null);
        showTime();
    }
    private void showTime() {
        updating=true;
        position.setValue((int)Math.round(progress*10000));
        clock.setText(clip==null ? "Static pose" :
            String.format(Locale.ROOT,"%.2f / %.2f s",progress*clip.duration(),clip.duration()));
        updating=false;
    }
    private void pause() {
        timer.stop();
        play.setText("Play");
    }
    private void playPause() {
        if (clip==null || loading || closed) return;
        if (timer.isRunning()) { pause(); return; }
        play.setText("Pause");
        last=System.nanoTime();
        timer.start();
    }
    private void changeSpeed() {
        rate=rate==1 ? 2 : rate==2 ? 0.5 : 1;
        speed.setText(rate==1 ? "1×" : rate==2 ? "2×" : "0.5×");
    }
    private void tick() {
        if (clip==null || !timer.isRunning()) return;
        long now=System.nanoTime();
        progress=(progress+(now-last)*1e-9*rate/clip.duration())%1;
        last=now;
        showTime();
        redraw();
    }
}
