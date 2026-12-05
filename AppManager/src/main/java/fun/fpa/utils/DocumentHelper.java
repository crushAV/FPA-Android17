package fun.fpa.utils;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.ByteArrayInputStream;
import java.io.StringWriter;

import javax.xml.parsers.DocumentBuilder;
import javax.xml.parsers.DocumentBuilderFactory;
import javax.xml.parsers.ParserConfigurationException;
import javax.xml.transform.Transformer;
import javax.xml.transform.TransformerFactory;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;

import fun.fpa.FPAApp;
import fun.fpa.utils.axml.AXMLDecoder;
import fun.fpa.utils.axml.AXMLEncoder;

/**
 * DocumentHelper 工具类，负责通用辅助逻辑。
 */
public class DocumentHelper {
    /**
     * 处理fromBytes相关逻辑。
     */
    public static Document fromBytes(byte[] bytes) throws Exception {
        AXMLDecoder decoder = new AXMLDecoder();
        String xmlStr = decoder.decode(new ByteArrayInputStream(bytes));
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        DocumentBuilder builder = factory.newDocumentBuilder();
        return builder.parse(new ByteArrayInputStream(xmlStr.getBytes()));
    }

    /**
     * 处理toBytes相关逻辑。
     */
    public static byte[] toBytes(Document document) throws Exception {
        TransformerFactory transformerFactory = TransformerFactory.newInstance();
        Transformer transformer = transformerFactory.newTransformer();
        DOMSource source = new DOMSource(document);
        StringWriter writer = new StringWriter();
        StreamResult result = new StreamResult(writer);
        transformer.transform(source, result);

        String modifiedXml = writer.toString();

        AXMLEncoder encoder = new AXMLEncoder();

        return encoder.encodeString(FPAApp.appContext, modifiedXml);
    }
}
