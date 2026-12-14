package com.matrixeater.fbx;

import java.awt.*;
import java.awt.image.BufferedImage;
import javax.swing.*;
import javax.swing.border.EmptyBorder;
import javax.swing.plaf.basic.BasicButtonUI;
import javax.swing.plaf.basic.BasicComboBoxUI;
import javax.swing.plaf.basic.BasicSliderUI;

/** A local look and feel, independent of the selected RMS editor theme. */
final class ViewerStyle {
    static final Color PANEL = new Color(0x19232e);
    static final Color BAR = new Color(0x111a23);
    static final Color LINE = new Color(0x31404f);
    static final Color TEXT = new Color(0xeaf1f6);
    static final Color MUTED = new Color(0xa6b6c6);
    static final Color ACCENT = new Color(0x65e0cc);
    static final Color ACTIVE = new Color(0x224544);
    static final Font BASE = new Font("Dialog", Font.PLAIN, 13);

    static JPanel panel(LayoutManager layout, Color color) {
        JPanel p = new JPanel(layout);
        p.setBackground(color);
        return p;
    }
    static JLabel label(String text, int size, Color color, boolean bold) {
        JLabel l = new JLabel();
        l.putClientProperty("html.disable", Boolean.TRUE);
        l.setText(text);
        l.setForeground(color);
        l.setFont(BASE.deriveFont(bold ? Font.BOLD : Font.PLAIN, (float)size));
        return l;
    }
    static JButton button(String title, boolean primary, Runnable action) {
        var button = new JButton(title);
        style(button, primary);
        button.addActionListener(e -> action.run());
        return button;
    }
    static JToggleButton toggle(String title, boolean selected, Runnable action) {
        var button = new JToggleButton(title, selected);
        style(button, false);
        button.addActionListener(e -> action.run());
        return button;
    }
    private static void style(AbstractButton button, boolean primary) {
        button.setUI(new BasicButtonUI() {
            @Override public void paint(Graphics graphics, JComponent c) {
                Graphics2D g = (Graphics2D)graphics.create();
                g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                boolean hot = button.getModel().isRollover() || button.hasFocus();
                Color background = button.isEnabled() && primary ? ACCENT :
                    button.isSelected() ? ACTIVE : hot ? LINE : new Color(0x253341);
                g.setColor(button.getModel().isPressed() ? background.darker() : background);
                g.fillRoundRect(0, 0, c.getWidth(), c.getHeight(), 9, 9);
                if (button.hasFocus() || button.isSelected()) {
                    g.setColor(ACCENT);
                    g.drawRoundRect(0, 0, c.getWidth()-1, c.getHeight()-1, 9, 9);
                }
                super.paint(g,c);
                g.dispose();
            }
            @Override protected void paintText(Graphics g, AbstractButton b, Rectangle rect, String title) {
                g.setColor(!b.isEnabled() ? new Color(0x83909c) :
                    primary ? BAR : b.isSelected() ? ACCENT : TEXT);
                g.drawString(title, rect.x, rect.y + g.getFontMetrics().getAscent());
            }
        });
        button.setFont(BASE.deriveFont(Font.BOLD, 12f));
        button.setOpaque(false);
        button.setRolloverEnabled(true);
        button.setContentAreaFilled(false);
        button.setBorder(new EmptyBorder(8,13,8,13));
        button.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
    }

    static JComboBox<Object> selector() {
        var box = new JComboBox<>();
        box.setUI(new BasicComboBoxUI() {
            @Override protected JButton createArrowButton() {
                JButton arrow = new JButton() {
                    @Override protected void paintComponent(Graphics g) {
                        g.setColor(isEnabled() ? ACCENT : MUTED);
                        int x=getWidth()/2, y=getHeight()/2;
                        g.fillPolygon(new int[]{x-4,x+4,x},new int[]{y-2,y-2,y+3},3);
                    }
                };
                arrow.setBorder(null);
                return arrow;
            }
            @Override public void paintCurrentValueBackground(Graphics g, Rectangle r, boolean focus) {
                g.setColor(PANEL); g.fillRect(r.x,r.y,r.width,r.height);
            }
        });
        box.setRenderer((list,item,index,selected,focus) -> {
            JLabel l = label(item == null ? "" : item.toString(), 13, selected ? ACCENT : TEXT, false);
            l.setOpaque(true);
            l.setBorder(new EmptyBorder(5,8,5,4));
            l.setBackground(selected ? ACTIVE : PANEL);
            return l;
        });
        box.setFont(BASE);
        box.setBackground(PANEL);
        box.setForeground(TEXT);
        box.setBorder(BorderFactory.createLineBorder(LINE));
        box.setPreferredSize(new Dimension(176,32));
        return box;
    }

    static JSlider timeline() {
        var slider = new JSlider(0,10000,0);
        slider.setOpaque(false);
        slider.setUI(new BasicSliderUI(slider) {
            @Override public void paintFocus(Graphics g) {}
            @Override public void paintTrack(Graphics g) {
                int y=trackRect.y+trackRect.height/2-2;
                g.setColor(LINE); g.fillRoundRect(trackRect.x,y,trackRect.width,4,4,4);
                g.setColor(ACCENT); g.fillRoundRect(trackRect.x,y,xPositionForValue(slider.getValue())-trackRect.x,4,4,4);
            }
            @Override public void paintThumb(Graphics g) {
                Graphics2D gg=(Graphics2D)g.create();
                gg.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
                gg.setColor(slider.isEnabled() ? ACCENT : LINE);
                gg.fillOval(thumbRect.x+thumbRect.width/2-6,thumbRect.y+thumbRect.height/2-6,12,12);
                gg.dispose();
            }
            @Override protected void scrollDueToClickInTrack(int direction) {
                slider.setValue(valueForXPosition(trackListenerX()));
            }
            private int trackListenerX() {
                Point p=slider.getMousePosition();
                return p == null ? thumbRect.x : p.x;
            }
        });
        return slider;
    }

    static BufferedImage icon() {
        var image = new BufferedImage(64,64,BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = image.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setStroke(new BasicStroke(4, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setColor(ACCENT);
        g.drawPolygon(new int[]{32,56,56,32,8,8},new int[]{5,18,46,59,46,18},6);
        g.drawLine(8,18,32,32); g.drawLine(56,18,32,32); g.drawLine(32,32,32,59);
        g.dispose();
        return image;
    }
}
