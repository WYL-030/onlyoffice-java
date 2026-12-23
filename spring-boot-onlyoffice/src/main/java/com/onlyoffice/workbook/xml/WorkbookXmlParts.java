package com.onlyoffice.workbook.xml;

import org.apache.poi.openxml4j.exceptions.InvalidFormatException;
import org.apache.poi.openxml4j.opc.PackagePart;
import org.apache.poi.openxml4j.opc.PackageRelationship;
import org.apache.poi.openxml4j.opc.TargetMode;
import org.apache.poi.util.XMLHelper;
import org.w3c.dom.Element;
import org.xml.sax.SAXException;

import java.io.IOException;
import java.io.InputStream;

/** 读取工作簿的可选 XML 部件，只沿着 XLSX 包内关系定位。@author WangYunL */
public final class WorkbookXmlParts {
    private static final String RELATION = "http://schemas.openxmlformats.org/officeDocument/2006/relationships";
    private static final String STRICT_RELATION = "http://purl.oclc.org/ooxml/officeDocument/relationships";
    private static final String RELATION_ID = "id";

    private WorkbookXmlParts() {
    }

    public static String relationshipId(Element element) {
        String id = element.getAttributeNS(RELATION, RELATION_ID);
        return id.isEmpty() ? element.getAttributeNS(STRICT_RELATION, RELATION_ID) : id;
    }

    public static boolean internal(PackageRelationship relationship, String suffix) {
        return relationship != null && relationship.getTargetMode() == TargetMode.INTERNAL
            && relationship.getRelationshipType().endsWith(suffix);
    }

    public static PackagePart related(PackagePart owner, PackageRelationship relationship) {
        try {
            return owner.getRelatedPart(relationship);
        } catch (InvalidFormatException invalid) {
            return null;
        }
    }

    public static Element root(PackagePart part) throws IOException {
        if (part == null) {
            return null;
        }
        try (InputStream input = part.getInputStream()) {
            return XMLHelper.newDocumentBuilder().parse(input).getDocumentElement();
        } catch (SAXException invalid) {
            return null;
        }
    }
}
