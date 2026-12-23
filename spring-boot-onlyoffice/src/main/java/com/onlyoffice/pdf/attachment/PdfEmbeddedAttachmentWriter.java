package com.onlyoffice.pdf.attachment;

import com.onlyoffice.pdf.page.PdfPagePlan;

import org.apache.pdfbox.cos.COSDictionary;
import org.apache.pdfbox.cos.COSName;
import org.apache.pdfbox.pdmodel.PDDocument;
import org.apache.pdfbox.pdmodel.PDDocumentNameDictionary;
import org.apache.pdfbox.pdmodel.PDEmbeddedFilesNameTreeNode;
import org.apache.pdfbox.pdmodel.common.PDNameTreeNode;
import org.apache.pdfbox.pdmodel.common.filespecification.PDComplexFileSpecification;
import org.apache.pdfbox.pdmodel.common.filespecification.PDEmbeddedFile;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.Collections;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** 保留已有附件及其他名称树，追加经授权的原始文件流。@author WangYunL */
final class PdfEmbeddedAttachmentWriter {
    private static final int MAX_DEPTH = 32;
    private static final int MAX_NODES = 4096;
    private static final int MAX_EXISTING = 2048;

    private PdfEmbeddedAttachmentWriter() {
    }

    static void write(PDDocument pdf, Path target, List<PdfAttachmentSources.Snapshot> selections) throws IOException {
        PDDocumentNameDictionary names = pdf.getDocumentCatalog().getNames();
        if (names == null) {
            names = new PDDocumentNameDictionary(pdf.getDocumentCatalog());
        }
        Map<String, PDComplexFileSpecification> files = new TreeMap<>();
        Set<COSDictionary> visited = Collections.newSetFromMap(new IdentityHashMap<>());
        collect(names.getEmbeddedFiles(), files, visited, 0);
        if (files.size() + selections.size() > MAX_EXISTING) {
            throw PdfPagePlan.invalid("成品的文档附件目录最多允许 2048 项");
        }
        Set<String> assigned = new HashSet<>(files.size());
        files.forEach((name, specification) -> {
            assigned.add(normalize(name));
            String displayName = specification.getFilename();
            if (displayName != null) {
                assigned.add(normalize(displayName));
            }
        });
        for (PdfAttachmentSources.Snapshot selection : selections) {
            String name = uniqueName(selection.document.getName(), assigned);
            files.put(name, embed(pdf, selection, name));
        }
        PDEmbeddedFilesNameTreeNode tree = new PDEmbeddedFilesNameTreeNode();
        tree.setNames(files);
        names.setEmbeddedFiles(tree);
        pdf.getDocumentCatalog().setNames(names);
        pdf.save(target.toFile());
    }

    private static void collect(PDNameTreeNode<PDComplexFileSpecification> node, Map<String, PDComplexFileSpecification> files,
                                Set<COSDictionary> visited, int depth) throws IOException {
        if (node == null) {
            return;
        }
        if (depth > MAX_DEPTH || !visited.add(node.getCOSObject()) || visited.size() > MAX_NODES) {
            throw new IOException("现有 PDF 附件目录超出可处理范围");
        }
        Map<String, PDComplexFileSpecification> local = node.getNames();
        if (local != null) {
            for (Map.Entry<String, PDComplexFileSpecification> entry : local.entrySet()) {
                if (entry.getValue() == null || files.putIfAbsent(entry.getKey(), entry.getValue()) != null
                    || files.size() > MAX_EXISTING) {
                    throw new IOException("现有 PDF 附件目录无效或过大");
                }
            }
        }
        List<PDNameTreeNode<PDComplexFileSpecification>> children = node.getKids();
        if (children != null) {
            for (PDNameTreeNode<PDComplexFileSpecification> child : children) {
                collect(child, files, visited, depth + 1);
            }
        }
    }

    private static String uniqueName(String original, Set<String> assigned) {
        if (assigned.add(normalize(original))) {
            return original;
        }
        int dot = original.lastIndexOf('.');
        String base = original.substring(0, dot);
        String extension = original.substring(dot);
        int number = 2;
        String candidate;
        do {
            candidate = base + " (" + number++ + ')' + extension;
        } while (!assigned.add(normalize(candidate)));
        return candidate;
    }

    private static String normalize(String value) {
        return Normalizer.normalize(value, Normalizer.Form.NFC).toLowerCase(Locale.ROOT);
    }

    private static PDComplexFileSpecification embed(PDDocument pdf, PdfAttachmentSources.Snapshot selected, String name) throws IOException {
        try (InputStream input = Files.newInputStream(selected.path)) {
            PDEmbeddedFile stream = new PDEmbeddedFile(pdf, input, COSName.FLATE_DECODE);
            stream.setSubtype(selected.document.format().mediaType());
            stream.setSize((int) Files.size(selected.path));
            PDComplexFileSpecification specification = new PDComplexFileSpecification();
            specification.setFile(name);
            specification.setFileUnicode(name);
            specification.setEmbeddedFile(stream);
            specification.setEmbeddedFileUnicode(stream);
            if (!selected.description.isEmpty()) {
                specification.setFileDescription(selected.description);
            }
            return specification;
        }
    }
}
