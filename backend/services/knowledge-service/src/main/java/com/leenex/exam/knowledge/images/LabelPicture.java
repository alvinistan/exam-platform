package com.leenex.exam.knowledge.images;

import com.leenex.exam.platform.web.ApiException;
import com.leenex.exam.platform.web.ProblemCode;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.FontMetrics;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;
import javax.imageio.ImageIO;

/**
 * Draws the labels on a picture (Phase 12): a white disc with a dark ring and the letter at each marker, and, when
 * asked, the part's name beside it. Questions use the letters-only picture, so it never gives the answer away. Large
 * pictures are scaled down to {@value #MAX_SIDE} pixels on the longer side; the result is a PNG.
 */
public final class LabelPicture {

    static final int MAX_SIDE = 1600;

    private LabelPicture() {
    }

    public static BufferedImage read(byte[] bytes) {
        try {
            BufferedImage image = ImageIO.read(new ByteArrayInputStream(bytes));
            if (image == null) {
                throw new ApiException(ProblemCode.VALIDATION_FAILED, "This image can't be read. Upload it again as PNG or JPEG.");
            }
            return image;
        } catch (IOException e) {
            throw new ApiException(ProblemCode.VALIDATION_FAILED, "This image can't be read. Upload it again as PNG or JPEG.");
        }
    }

    public static byte[] draw(BufferedImage source, List<ImageLabels.Marker> markers, boolean withNames) {
        double scale = Math.min(1.0, (double) MAX_SIDE / Math.max(source.getWidth(), source.getHeight()));
        int w = Math.max(1, (int) Math.round(source.getWidth() * scale));
        int h = Math.max(1, (int) Math.round(source.getHeight() * scale));
        BufferedImage out = new BufferedImage(w, h, BufferedImage.TYPE_INT_RGB);
        Graphics2D g = out.createGraphics();
        try {
            g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
            g.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            g.setColor(Color.WHITE);
            g.fillRect(0, 0, w, h);
            g.drawImage(source, 0, 0, w, h, null);

            int radius = Math.max(11, Math.min(w, h) / 30);
            Font letterFont = new Font(Font.SANS_SERIF, Font.BOLD, (int) Math.round(radius * 1.15));
            Font nameFont = new Font(Font.SANS_SERIF, Font.BOLD, Math.max(12, (int) Math.round(radius * 0.9)));
            for (ImageLabels.Marker m : markers) {
                int cx = (int) Math.round(m.x() * (w - 1));
                int cy = (int) Math.round(m.y() * (h - 1));
                g.setColor(Color.WHITE);
                g.fillOval(cx - radius, cy - radius, radius * 2, radius * 2);
                g.setColor(new Color(0x14, 0x18, 0x2B));
                g.setStroke(new BasicStroke(Math.max(2f, radius / 6f)));
                g.drawOval(cx - radius, cy - radius, radius * 2, radius * 2);
                g.setFont(letterFont);
                FontMetrics fm = g.getFontMetrics();
                g.drawString(m.letter(), cx - fm.stringWidth(m.letter()) / 2, cy + (fm.getAscent() - fm.getDescent()) / 2);
                if (withNames && m.named()) {
                    g.setFont(nameFont);
                    FontMetrics nm = g.getFontMetrics();
                    String name = m.text().strip();
                    int tw = nm.stringWidth(name) + 12;
                    int tx = cx + radius + 4;
                    if (tx + tw > w) {
                        tx = Math.max(0, cx - radius - 4 - tw);
                    }
                    int ty = cy - nm.getHeight() / 2 - 3;
                    g.setColor(new Color(255, 255, 255, 230));
                    g.fillRoundRect(tx, ty, tw, nm.getHeight() + 6, 8, 8);
                    g.setColor(new Color(0x14, 0x18, 0x2B));
                    g.drawString(name, tx + 6, ty + 3 + nm.getAscent());
                }
            }
        } finally {
            g.dispose();
        }
        try {
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            ImageIO.write(out, "png", bytes);
            return bytes.toByteArray();
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
