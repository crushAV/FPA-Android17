package fun.fpa.utils;

import org.w3c.dom.Document;
import org.w3c.dom.Element;
import org.w3c.dom.NodeList;

import java.io.ByteArrayInputStream;
import java.io.StringWriter;
import java.nio.charset.StandardCharsets;

import javax.xml.XMLConstants;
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
        // 输入的二进制 AndroidManifest 来自待 Patch 的外部 APK，按不可信 XML 处理。
        // 正常清单不会出现 DOCTYPE/ENTITY；先直接拒绝，再用解析器开关做第二层防护。
        String upper = xmlStr.toUpperCase(java.util.Locale.ROOT);
        if (upper.contains("<!DOCTYPE") || upper.contains("<!ENTITY")) {
            throw new IllegalArgumentException("DOCTYPE/ENTITY is not allowed in AndroidManifest");
        }
        DocumentBuilderFactory factory = DocumentBuilderFactory.newInstance();
        trySetFeature(factory, "http://apache.org/xml/features/disallow-doctype-decl", true);
        trySetFeature(factory, "http://xml.org/sax/features/external-general-entities", false);
        trySetFeature(factory, "http://xml.org/sax/features/external-parameter-entities", false);
        trySetFeature(factory, "http://apache.org/xml/features/nonvalidating/load-external-dtd", false);
        try {
            factory.setXIncludeAware(false);
        } catch (Throwable ignored) {
        }
        try {
            factory.setExpandEntityReferences(false);
        } catch (Throwable ignored) {
        }
        DocumentBuilder builder = factory.newDocumentBuilder();
        return builder.parse(new ByteArrayInputStream(xmlStr.getBytes(StandardCharsets.UTF_8)));
    }

    private static void trySetFeature(DocumentBuilderFactory factory, String feature, boolean value) {
        try {
            factory.setFeature(feature, value);
        } catch (Throwable ignored) {
            // 不同 Android 版本的 XML 实现支持的特性不完全一致；
            // DOCTYPE 预检已经兜底，这里不支持时不阻断正常 Patch。
        }
    }

    /**
     * 处理toBytes相关逻辑。
     */
    public static byte[] toBytes(Document document) throws Exception {
        TransformerFactory transformerFactory = TransformerFactory.newInstance();
        try {
            transformerFactory.setFeature(XMLConstants.FEATURE_SECURE_PROCESSING, true);
        } catch (Throwable ignored) {
        }
        try {
            // Android 的 XMLConstants 未暴露这两个属性常量，直接使用标准属性 URI。
            transformerFactory.setAttribute(
                    "http://javax.xml.XMLConstants/property/accessExternalDTD", "");
            transformerFactory.setAttribute(
                    "http://javax.xml.XMLConstants/property/accessExternalStylesheet", "");
        } catch (Throwable ignored) {
        }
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
