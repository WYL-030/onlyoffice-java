package com.onlyoffice.workbook.copy;

import com.onlyoffice.workbook.comparison.WorkbookComparisonSource;

import org.apache.poi.util.XMLHelper;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTBookView;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTBookViews;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTSheet;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.CTWorkbook;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.STSheetState;
import org.openxmlformats.schemas.spreadsheetml.x2006.main.WorkbookDocument;
import org.springframework.util.StreamUtils;
import org.w3c.dom.Element;
import org.w3c.dom.Node;
import org.xml.sax.SAXException;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Collections;
import java.util.Enumeration;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import java.util.zip.ZipOutputStream;
import javax.xml.transform.TransformerException;
import javax.xml.transform.dom.DOMSource;
import javax.xml.transform.stream.StreamResult;

/** 只替换可见性和活动视图所涉及的 XML，其他包部件逐字节复用。@author WangYunL */
final class WorkbookVisibilityPackage {
    private WorkbookVisibilityPackage() {
    }

    static void write(WorkbookComparisonSource source, WorkbookDocument document,
                      Set<Integer> hiddenChanges, Path output) throws IOException {
        Map<Integer, Set<String>> activate = adjustViews(document.getWorkbook());
        Map<String, Integer> updatedSheets = affectedParts(source, hiddenChanges, activate.keySet());
        String workbookPart = source.workbook.getPackagePart().getPartName().getName().substring(1);
        try (ZipFile input = new ZipFile(source.snapshot.toFile());
             ZipOutputStream zip = new ZipOutputStream(new BufferedOutputStream(Files.newOutputStream(output)))) {
            if (input.getEntry(workbookPart) == null || updatedSheets.keySet().stream().anyMatch(part -> input.getEntry(part) == null)) {
                throw new IOException("工作簿缺少所需部件");
            }
            Enumeration<? extends ZipEntry> entries = input.entries();
            while (entries.hasMoreElements()) {
                ZipEntry entry = entries.nextElement();
                String name = entry.getName();
                if (name.startsWith("_xmlsignatures/")) {
                    throw WorkbookVisibilityCopy.invalid("工作簿包含数字签名，无法生成可见性副本");
                }
                zip.putNextEntry(new ZipEntry(name));
                if (name.equals(workbookPart)) {
                    document.save(zip);
                } else if (!entry.isDirectory()) {
                    try (InputStream content = input.getInputStream(entry)) {
                        Integer index = updatedSheets.get(name);
                        if (index == null) {
                            StreamUtils.copy(content, zip);
                        } else {
                            updateSelections(content, zip, hiddenChanges.contains(index),
                                activate.getOrDefault(index, Collections.emptySet()));
                        }
                    }
                }
                zip.closeEntry();
            }
        }
    }

    private static Map<String, Integer> affectedParts(WorkbookComparisonSource source, Set<Integer> hidden, Set<Integer> active) {
        Set<Integer> indexes = new HashSet<>(hidden);
        indexes.addAll(active);
        Map<String, Integer> parts = new HashMap<>(indexes.size());
        for (Integer index : indexes) {
            String part = source.workbook.getSheetAt(index).getPackagePart().getPartName().getName().substring(1);
            parts.put(part, index);
        }
        return parts;
    }

    /** 隐藏原活动表时，按源顺序激活第一张可见表，并修正隐藏的标签起点。@author WangYunL */
    private static Map<Integer, Set<String>> adjustViews(CTWorkbook workbook) {
        List<CTSheet> sheets = workbook.getSheets().getSheetList();
        int first = 0;
        while (first < sheets.size() && !visible(sheets, first)) {
            first++;
        }
        if (first == sheets.size()) {
            throw WorkbookVisibilityCopy.invalid("副本必须保留至少一张可见工作表");
        }
        Map<Integer, Set<String>> activate = new HashMap<>(4);
        if (!workbook.isSetBookViews() && first == 0) {
            return activate;
        }
        CTBookViews views = workbook.isSetBookViews() ? workbook.getBookViews() : workbook.addNewBookViews();
        if (views.sizeOfWorkbookViewArray() == 0 && first != 0) {
            views.addNewWorkbookView();
        }
        for (int index = 0; index < views.sizeOfWorkbookViewArray(); index++) {
            CTBookView view = views.getWorkbookViewArray(index);
            if (!visible(sheets, view.getActiveTab())) {
                view.setActiveTab(first);
                activate.computeIfAbsent(first, key -> new HashSet<>()).add(Integer.toString(index));
            }
            if (!visible(sheets, view.getFirstSheet())) {
                view.setFirstSheet(first);
            }
        }
        return activate;
    }

    private static boolean visible(List<CTSheet> sheets, long index) {
        if (index < 0 || index >= sheets.size()) {
            return false;
        }
        CTSheet state = sheets.get((int) index);
        return !state.isSetState() || STSheetState.VISIBLE.equals(state.getState());
    }

    private static void updateSelections(InputStream input, ZipOutputStream output, boolean hidden, Set<String> active)
        throws IOException {
        try {
            Element root = XMLHelper.newDocumentBuilder().parse(input).getDocumentElement();
            String namespace = root.getNamespaceURI();
            for (Node group = root.getFirstChild(); group != null; group = group.getNextSibling()) {
                if (group instanceof Element && "sheetViews".equals(group.getLocalName()) && namespace.equals(group.getNamespaceURI())) {
                    updateViewGroup(group, namespace, hidden, active);
                }
            }
            XMLHelper.newTransformer().transform(new DOMSource(root.getOwnerDocument()), new StreamResult(output));
        } catch (SAXException | TransformerException failure) {
            throw new IOException("无法读取工作表视图", failure);
        }
    }

    private static void updateViewGroup(Node group, String namespace, boolean hidden, Set<String> active) {
        for (Node node = group.getFirstChild(); node != null; node = node.getNextSibling()) {
            if (node instanceof Element && "sheetView".equals(node.getLocalName()) && namespace.equals(node.getNamespaceURI())) {
                Element view = (Element) node;
                if (hidden) {
                    view.removeAttribute("tabSelected");
                } else if (active.contains(view.getAttribute("workbookViewId"))) {
                    view.setAttribute("tabSelected", "1");
                }
            }
        }
    }
}
