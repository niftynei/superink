package dev.superink;

import java.awt.image.BufferedImage;
import java.io.File;
import javax.imageio.ImageIO;

/** Host-side rendering check through InkDocument and its JNI bridge. */
public final class InkProof {
    private final InkDocument page = new InkDocument(1000, 480, 20000, 128);

    private void mark(boolean erase, double diameter, double x, double y) {
        if (!page.begin(erase, (float)diameter, (float)x, (float)y, 1))
            throw new AssertionError("begin");
    }

    private void point(double x, double y, double pressure, int ms) {
        if (!page.append((float)x, (float)y, (float)pressure, ms))
            throw new AssertionError("append");
    }

    private void draw() {
        // A family of pen widths with a light-to-heavy pressure ramp.
        for (int row=0; row<4; row++) {
            int y = 55 + row*42;
            if (!page.begin(false, 2 << row, 55, y, 0)) throw new AssertionError();
            for (int i=1; i<=890; i++) point(55+i, y, i/890.0, i);
            page.commit();
        }
        // Repeated loops reveal gaps between samples and changes at crossings.
        mark(false, 12, 55, 310);
        for (int i=1; i<=1700; i++) {
            double t = 18*Math.PI*i/1700;
            point(55 + 890.0*i/1700 + 35*Math.sin(t), 260 + 50*Math.cos(t),
                (1-Math.cos(t))/2, i);
        }
        page.commit();
        // Short diagonal strokes, a round eraser cut and isolated dots.
        for (int i=0; i<40; i++) {
            mark(false, 5, 55+i*12, 425);
            point(95+i*12, 365, 1, 1);
            page.commit();
        }
        mark(true, 20, 55, 395);
        point(575, 395, 1, 1);
        page.commit();
        for (int i=0; i<9; i++) {
            mark(false, 3+i*4, 620+39*i, 395);
            page.commit();
        }
    }

    public static void main(String[] args) throws Exception {
        InkProof proof = new InkProof();
        proof.draw();
        InkDocument doc = proof.page;
        int[] pixels = new int[doc.width*doc.height];
        doc.readPixels(0,0,doc.width,doc.height,pixels);
        BufferedImage image = new BufferedImage(doc.width,doc.height,BufferedImage.TYPE_INT_RGB);
        image.setRGB(0,0,doc.width,doc.height,pixels,0,doc.width);
        ImageIO.write(image,"png",new File("build/ink-proof.png"));
    }
}
