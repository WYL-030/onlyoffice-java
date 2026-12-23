package com.onlyoffice.presentation.slide;

import org.apache.poi.openxml4j.exceptions.OpenXML4JException;
import org.apache.poi.openxml4j.opc.OPCPackage;
import org.apache.poi.openxml4j.opc.PackagePart;
import org.apache.poi.openxml4j.opc.PackagePartName;
import org.apache.poi.openxml4j.opc.PackageRelationship;
import org.apache.poi.openxml4j.opc.PackagingURIHelper;
import org.apache.poi.openxml4j.opc.RelationshipSource;
import org.apache.poi.openxml4j.opc.TargetMode;

import java.io.IOException;
import java.io.OutputStream;
import java.net.URI;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashSet;
import java.util.Set;

/** 在 OPC 层移除备注页和入口关系，保留幻灯片 XML 及其它资源部件。@author WangYunL */
final class PresentationNotesCopyPackage {
    private static final String NOTES_TYPE = "application/vnd.openxmlformats-officedocument.presentationml.notesSlide+xml";
    private static final String SIGNATURE_TYPE = "application/vnd.openxmlformats-package.digital-signature";
    private static final String NOTES_REL = "/notesSlide";
    private final OPCPackage source;
    private final Set<URI> notes = new HashSet<>();
    private boolean signed;

    PresentationNotesCopyPackage(OPCPackage source) throws OpenXML4JException {
        this.source = source;
        for (PackagePart part : source.getParts()) {
            if (NOTES_TYPE.equals(part.getContentType())) {
                notes.add(part.getPartName().getURI());
            }
            signed |= part.getContentType().startsWith(SIGNATURE_TYPE) || part.getPartName().getName().startsWith("/_xmlsignatures/");
        }
    }

    int count() {
        return notes.size();
    }

    boolean signed() {
        return signed;
    }

    /** 使用输出流单独写入产物，由调用者放弃内存包的改动。@author WangYunL */
    void write(Path output) throws IOException, OpenXML4JException {
        stripLinks(source, PackagingURIHelper.PACKAGE_ROOT_URI);
        for (PackagePart part : source.getParts()) {
            PackagePartName name = part.getPartName();
            if (notes.contains(name.getURI())) {
                source.removePart(name);
            } else if (!part.isRelationshipPart()) {
                stripLinks(part, name.getURI());
            }
        }
        try (OutputStream stream = Files.newOutputStream(output)) {
            source.save(stream);
        }
    }

    /** 同时识别备注关系类型，以及其它指向被移除部件的内部关系。@author WangYunL */
    private void stripLinks(RelationshipSource owner, URI parent) throws OpenXML4JException {
        Set<String> removed = new HashSet<>();
        for (PackageRelationship relation : owner.getRelationships()) {
            if (isNotesLink(relation, parent)) {
                removed.add(relation.getId());
            }
        }
        removed.forEach(owner::removeRelationship);
    }

    private boolean isNotesLink(PackageRelationship relation, URI parent) {
        if (relation.getRelationshipType().endsWith(NOTES_REL)) {
            return true;
        }
        return relation.getTargetMode() == TargetMode.INTERNAL &&
            notes.contains(PackagingURIHelper.resolvePartUri(parent, relation.getTargetURI()));
    }

    /** 重新读取产物后确认所有备注部件及备注入口均已移除。@author WangYunL */
    boolean clean() throws OpenXML4JException {
        if (!notes.isEmpty() || hasNotesLink(source)) {
            return false;
        }
        for (PackagePart part : source.getParts()) {
            if (!part.isRelationshipPart() && hasNotesLink(part)) {
                return false;
            }
        }
        return true;
    }

    private static boolean hasNotesLink(RelationshipSource owner) throws OpenXML4JException {
        for (PackageRelationship relation : owner.getRelationships()) {
            if (relation.getRelationshipType().endsWith(NOTES_REL)) {
                return true;
            }
        }
        return false;
    }
}
