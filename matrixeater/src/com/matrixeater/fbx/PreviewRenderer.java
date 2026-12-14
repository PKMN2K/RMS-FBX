package com.matrixeater.fbx;

import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.awt.image.DataBufferInt;
import java.util.Arrays;
import java.util.BitSet;

import com.matrixeater.fbx.FbxScene.Bounds;
import com.matrixeater.fbx.FbxScene.MapImage;
import com.matrixeater.fbx.FbxScene.Material;

/** Orthographic software viewport. Does not create an OpenGL context or require RMS data files. */
final class PreviewRenderer {
    enum Mode { TEXTURED, SOLID, WIREFRAME }
    record View(double yaw, double pitch, double zoom, double panX, double panY,
                Mode mode, boolean grid, boolean bones, BitSet hidden) {}
    private static final Material PLAIN = new Material(0xb7c8d8, null);
    private final double[] vx = new double[3], vy = new double[3], vz = new double[3];
    private final double[] shade = new double[3], glint = new double[3];
    private float[] depth = new float[0];
    private int[] pixels;
    private int w, h;
    private double sy, cy, sp, cp, scale, midX, midY;
    private Mode mode;

    void render(FbxScene scene, View view, BufferedImage target) {
        w = target.getWidth();
        h = target.getHeight();
        pixels = ((DataBufferInt)target.getRaster().getDataBuffer()).getData();
        if (depth.length != w*h) depth = new float[w*h];
        Arrays.fill(depth, Float.NEGATIVE_INFINITY);
        sy = Math.sin(view.yaw()); cy = Math.cos(view.yaw());
        sp = Math.sin(view.pitch()); cp = Math.cos(view.pitch());
        Bounds b = scene.bounds;
        scale = 0.455 * Math.min(w, h) * view.zoom() / b.radius();
        midX = w * 0.5 + view.panX();
        midY = h * 0.5 + view.panY();
        mode = view.mode();
        Graphics2D g = target.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setPaint(new GradientPaint(0, 0, new Color(0x202c38), 0, h, new Color(0x10171f)));
            g.fillRect(0, 0, w, h);
            if (view.grid()) grid(g, b);
            float[] data = scene.pose;
            for (int t = 0; t < scene.info.triangles(); t++) {
                if (view.hidden().get(scene.groups[2*t])) continue;
                int mat = scene.groups[2*t + 1];
                Material surface = mode == Mode.SOLID || mat < 0 ? PLAIN : scene.materials[mat];
                for (int k = 0; k < 3; k++) {
                    int i = t*18 + k*6;
                    project(k, data[i]-b.x(), data[i+1]-b.y(), data[i+2]-b.z());
                    light(k, data[i+3], data[i+4], data[i+5]);
                }
                triangle(surface, scene.uv, t*6);
            }
            if (view.bones()) skeleton(g, scene);
            axes(g);
        } finally {
            g.dispose();
        }
    }

    private void project(int k, double x, double y, double z) {
        double d = sy*x + cy*z;
        vx[k] = midX + (cy*x - sy*z)*scale;
        vy[k] = midY + (sp*d - cp*y)*scale;
        vz[k] = cp*d + sp*y;
    }

    private void light(int k, double x, double y, double z) {
        double u = cy*x - sy*z, d = sy*x + cy*z, v = cp*y - sp*d, n = sp*y + cp*d;
        double key = Math.max(0, -0.48*u + 0.68*v + 0.55*n);
        double fill = Math.max(0, 0.86*u + 0.18*v + 0.45*n);
        double rim = Math.max(0, 0.76*u + 0.58*v - 0.29*n);
        double spec = Math.max(0, -0.28*u + 0.38*v + 0.88*n);
        spec *= spec; spec *= spec; spec *= spec; spec *= spec;
        shade[k] = 0.43 + 0.54 * key + 0.19 * fill + 0.11*v;
        glint[k] = 42*spec + 38*rim*rim*rim + 3;
    }

    private void triangle(Material material, float[] uv, int offset) {
        double x0 = vx[0], y0 = vy[0], x1 = vx[1], y1 = vy[1], x2 = vx[2], y2 = vy[2];
        double area = (x1-x0)*(y2-y0) - (y1-y0)*(x2-x0);
        if (!Double.isFinite(area) || Math.abs(area) < 1e-7) return;
        int left = Math.max(0, (int)Math.floor(Math.min(x0, Math.min(x1,x2))));
        int right = Math.min(w-1, (int)Math.ceil(Math.max(x0, Math.max(x1,x2))));
        int top = Math.max(0, (int)Math.floor(Math.min(y0, Math.min(y1,y2))));
        int bottom = Math.min(h-1, (int)Math.ceil(Math.max(y0, Math.max(y1,y2))));
        if (right < left || bottom < top) return;

        // Barycentric gradients are constant across an orthographic triangle.
        double dax = (y1-y2)/area, day = (x2-x1)/area;
        double dbx = (y2-y0)/area, dby = (x0-x2)/area;
        boolean wire = mode == Mode.WIREFRAME;
        double ea = wire ? 0.8*Math.sqrt(dax*dax+day*day) : 0;
        double eb = wire ? 0.8*Math.sqrt(dbx*dbx+dby*dby) : 0;
        double ec = wire ? 0.8*Math.sqrt((dax+dbx)*(dax+dbx)+(day+dby)*(day+dby)) : 0;
        MapImage image = material.texture();
        for (int y = top; y <= bottom; y++) {
            double a = (left+0.5-x2)*dax + (y+0.5-y2)*day;
            double b = (left+0.5-x2)*dbx + (y+0.5-y2)*dby;
            int index = y*w+left;
            for (int x = left; x <= right; x++, index++, a+=dax, b+=dbx) {
                double c = 1-a-b;
                if (a < -1e-8 || b < -1e-8 || c < -1e-8) continue;
                float z = (float)(a*vz[0]+b*vz[1]+c*vz[2]);
                if (!(z > depth[index])) continue;
                int rgb = material.color();
                if (image != null && !wire) {
                    double u = a*uv[offset] + b*uv[offset+2] + c*uv[offset+4];
                    double v = a*uv[offset+1] + b*uv[offset+3] + c*uv[offset+5];
                    int tx = Math.min(image.width()-1, (int)((u-Math.floor(u))*image.width()));
                    int ty = Math.min(image.height()-1, (int)((v-Math.floor(v))*image.height()));
                    rgb = image.pixels()[ty*image.width()+tx];
                    if ((rgb >>> 24) < 96) continue;
                }
                depth[index] = z;
                if (wire) {
                    pixels[index] = a < ea || b < eb || c < ec ? 0x77d6d1 : 0x253e4a;
                } else {
                    double light = a*shade[0] + b*shade[1] + c*shade[2];
                    double sheen = a*glint[0] + b*glint[1] + c*glint[2];
                    int r = Math.min(255,(int)(((rgb >> 16)&255)*light + sheen));
                    int g = Math.min(255,(int)(((rgb >> 8)&255)*light + sheen));
                    int blue = Math.min(255,(int)((rgb&255)*light + 1.13*sheen));
                    pixels[index] = (r<<16) | (g<<8) | blue;
                }
            }
        }
    }

    private void grid(Graphics2D g, Bounds b) {
        double y = b.floor()-b.y(), stride = b.radius()/4, span = stride*14;
        for (int i=-14; i<=14; i++) {
            double at = stride*i;
            g.setColor(new Color(143,173,195, i == 0 ? 62 : 24));
            project(0, -span, y, at); project(1, span, y, at);
            line(g);
            project(0, at, y, -span); project(1, at, y, span);
            line(g);
        }
    }
    private void line(Graphics2D g) {
        g.drawLine((int)vx[0], (int)vy[0], (int)vx[1], (int)vy[1]);
    }
    private void skeleton(Graphics2D g, FbxScene scene) {
        Bounds b = scene.bounds;
        float[] p = scene.pose;
        for (int i=scene.info.triangles()*18; i<p.length; i+=6) {
            project(0, p[i]-b.x(), p[i+1]-b.y(), p[i+2]-b.z());
            project(1, p[i+3]-b.x(), p[i+4]-b.y(), p[i+5]-b.z());
            g.setStroke(new BasicStroke(5)); g.setColor(new Color(0x12212b)); line(g);
            g.setStroke(new BasicStroke(2)); g.setColor(new Color(0xffcf69)); line(g);
            g.fillOval((int)vx[1]-4,(int)vy[1]-4,8,8);
        }
    }
    private void axes(Graphics2D g) {
        g.setStroke(new BasicStroke(2, BasicStroke.CAP_ROUND, BasicStroke.JOIN_ROUND));
        g.setFont(g.getFont().deriveFont(11f));
        axis(g, "X", cy, sp*sy, 0xf49484);
        axis(g, "Y", 0, -cp, 0x93dbac);
        axis(g, "Z", -sy, sp*cy, 0x81bdff);
    }
    private void axis(Graphics2D g, String label, double dx, double dy, int color) {
        g.setColor(new Color(color));
        g.drawLine(52, h-53, 52+(int)(24*dx), h-53+(int)(24*dy));
        g.drawString(label, 48+(int)(35*dx), h-49+(int)(35*dy));
    }
}
