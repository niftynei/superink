package dev.superink.sketchpad;

import dev.superink.InkDocument;

/** An editable sheet that exercises the public API without stylus hardware. */
final class Calibration {
    static InkDocument sheet(int width, int height) {
        InkDocument doc = new InkDocument(width,height,262144,8192);
        float w = width * 0.8f;
        float x0 = width * 0.1f, y0 = height * 0.1f;
        float unit = Math.min(w,height * 0.9f);
        for (int i=0; i<4; i++) {
            float y = y0 + i*unit*.045f;
            start(doc,false,unit*(i+1)*.0035f,x0,y,0);
            for (int j=1; j<=300; j++) point(doc,x0+j*w/300,y,j/300f,j);
            doc.commit();
        }
        float mid = y0 + .30f*unit;
        start(doc,false,unit*.014f,x0,mid+unit*.085f,0);
        for (int i=1; i<=1600; i++) {
            double t = Math.PI*16*i/1600;
            point(doc,x0+w*(i/1600f+.043f*(float)Math.sin(t)),
                    mid+.085f*unit*(float)Math.cos(t),.5f-.5f*(float)Math.cos(t),i);
        }
        doc.commit();
        float y = y0 + .536f*unit;
        for (int i=0; i<30; i++) {
            float x = x0 + i*w*.019f;
            start(doc,false,unit*.006f,x,y,1);
            point(doc,x+.04f*w,y-.07f*unit,1,8);
            doc.commit();
        }
        start(doc,true,unit*.017f,x0,y-.035f*unit,1);
        point(doc,x0+.6f*w,y-.035f*unit,1,29);
        doc.commit();
        for (int i=0; i<7; i++) {
            start(doc,false,(i+1)*unit*.006f,x0+w*(.67f+.055f*i),y-.035f*unit,1);
            doc.commit();
        }
        return doc;
    }

    private static void start(InkDocument doc, boolean erase, float d, float x, float y, float p) {
        if (!doc.begin(erase,Math.min(256,Math.max(1,d)),x,y,p))
            throw new IllegalStateException("Calibration stroke rejected");
    }

    private static void point(InkDocument doc, float x, float y, float p, int ms) {
        if (!doc.append(x,y,p,ms)) throw new IllegalStateException("Calibration sample rejected");
    }
}
