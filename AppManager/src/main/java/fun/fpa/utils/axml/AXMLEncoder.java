package fun.fpa.utils.axml;

import android.content.Context;


import org.xmlpull.v1.XmlPullParser;
import org.xmlpull.v1.XmlPullParserException;
import org.xmlpull.v1.XmlPullParserFactory;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.StringReader;

import fun.fpa.utils.axml.utils.Chunk;
import fun.fpa.utils.axml.utils.IntWriter;
import fun.fpa.utils.axml.utils.StringPoolChunk;
import fun.fpa.utils.axml.utils.TagChunk;
import fun.fpa.utils.axml.utils.XmlChunk;

/**
 * 负责AXMLEncoder相关逻辑。
 */
public class AXMLEncoder {

    /**
     * Config 配置类，负责承载或管理相关配置。
     */
    public static class Config {
        public static StringPoolChunk.Encoding encoding = StringPoolChunk.Encoding.UNICODE;
        public static int defaultReferenceRadix = 16;
    }

    /**
     * 处理encodeString相关逻辑。
     */
    public byte[] encodeString(Context context, String xml) throws XmlPullParserException, IOException {
        if (xml != null) {
            String upper = xml.toUpperCase(java.util.Locale.ROOT);
            if (upper.contains("<!DOCTYPE") || upper.contains("<!ENTITY")) {
                throw new IOException("DOCTYPE/ENTITY is not allowed");
            }
        }
        XmlPullParserFactory f = XmlPullParserFactory.newInstance();
        f.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES,true);
        XmlPullParser p = f.newPullParser();
        p.setInput(new StringReader(xml));
        return encode(context,p);
    }

    /**
     * 处理encode相关逻辑。
     */
    private static byte[] encode(Context context, XmlPullParser p) throws XmlPullParserException, IOException {
        XmlChunk chunk = new XmlChunk(context);
        TagChunk current = null;
        for (int i=p.getEventType(); i!=XmlPullParser.END_DOCUMENT; i=p.next()) {
            switch (i){
                case XmlPullParser.START_TAG:
                    current = new TagChunk(current == null ? chunk : current, p);
                    break;
                case XmlPullParser.END_TAG:
                    Chunk c = current.getParent();
                    current = c instanceof TagChunk?(TagChunk)c:null;
                    break;
                default:
                    break;

            }
        }
        ByteArrayOutputStream os=new ByteArrayOutputStream();
        IntWriter w = new IntWriter(os);
        chunk.write(w);
        w.close();
        return os.toByteArray();
    }

}
