package com.onlyoffice.workbook.comparison.chart;

import com.onlyoffice.workbook.comparison.WorkbookTableFilters;

import org.apache.poi.openxml4j.exceptions.InvalidFormatException;
import org.apache.poi.openxml4j.opc.PackagePart;
import org.apache.poi.openxml4j.opc.PackageRelationship;
import org.apache.poi.ss.util.CellRangeAddress;
import org.apache.poi.xssf.usermodel.XSSFSheet;
import org.apache.poi.xssf.usermodel.XSSFWorkbook;
import org.w3c.dom.Element;
import org.w3c.dom.Node;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Predicate;

import static com.onlyoffice.workbook.xml.WorkbookRuleXml.child;
import static com.onlyoffice.workbook.xml.WorkbookRuleXml.children;
import static com.onlyoffice.workbook.xml.WorkbookXmlParts.internal;
import static com.onlyoffice.workbook.xml.WorkbookXmlParts.related;
import static com.onlyoffice.workbook.xml.WorkbookXmlParts.relationshipId;
import static com.onlyoffice.workbook.xml.WorkbookXmlParts.root;

/** 读取工作表实际引用的透视表和缓存在 XLSX 包中的字段定义。@author WangYunL */
final class WorkbookPivotReader {
    private static final String PIVOT = "/pivotTable";
    private static final String CACHE = "/pivotCacheDefinition";
    private static final String PIVOT_DEFINITION = "pivotTableDefinition";
    private static final String CACHE_DEFINITION = "pivotCacheDefinition";
    private static final String CACHE_ID = "cacheId";
    private static final String WORKBOOK_CACHES = "pivotCaches";
    private static final String CACHE_ENTRY = "pivotCache";
    private final XSSFWorkbook workbook;
    private final Map<String, PackagePart> registeredCaches = new LinkedHashMap<>();
    private final Map<String, WorkbookPivotCache> caches = new LinkedHashMap<>();

    private WorkbookPivotReader(XSSFWorkbook workbook) {
        this.workbook = workbook;
        PackagePart root = workbook.getPackagePart();
        Node document = workbook.getCTWorkbook().getDomNode();
        for (Element entry : children(child(document, WORKBOOK_CACHES), CACHE_ENTRY)) {
            PackageRelationship relation = root.getRelationship(relationshipId(entry));
            if (internal(relation, CACHE)) {
                registeredCaches.put(entry.getAttribute(CACHE_ID), related(root, relation));
            }
        }
    }

    static List<Table> read(XSSFWorkbook workbook) throws IOException {
        return read(workbook, name -> true);
    }

    /** 只遍历比较范围内的工作表关系。@author WangYunL */
    static List<Table> read(XSSFWorkbook workbook, Predicate<String> included) throws IOException {
        WorkbookPivotReader reader = new WorkbookPivotReader(workbook);
        List<Table> tables = new ArrayList<>();
        for (int i = 0; i < workbook.getNumberOfSheets(); i++) {
            XSSFSheet sheet = workbook.getSheetAt(i);
            if (included.test(sheet.getSheetName())) {
                reader.readSheet(sheet, tables);
            }
        }
        return tables;
    }

    private void readSheet(XSSFSheet sheet, List<Table> tables) throws IOException {
        PackagePart owner = sheet.getPackagePart();
        try {
            for (PackageRelationship relationship : owner.getRelationships()) {
                if (internal(relationship, PIVOT)) {
                    readTable(related(owner, relationship), sheet.getSheetName(), tables);
                }
            }
        } catch (InvalidFormatException invalid) {
            // 可选透视部件关系损坏时，继续对照其它工作表及单元格。@author WangYunL
        }
    }

    private void readTable(PackagePart part, String sheet, List<Table> tables) throws IOException {
        Element definition = root(part);
        if (definition == null || !PIVOT_DEFINITION.equals(definition.getLocalName())) {
            return;
        }
        String name = definition.getAttribute("name");
        if (name.isEmpty()) {
            return;
        }
        WorkbookPivotCache cache = readCache(cachePart(part, definition.getAttribute(CACHE_ID)));
        Element location = child(definition, "location");
        CellRangeAddress range = location == null ? null : WorkbookTableFilters.range(location.getAttribute("ref"));
        WorkbookPivotDefinition settings = new WorkbookPivotDefinition(definition, cache, workbook.getStylesSource());
        tables.add(new Table(name, sheet, range == null ? "" : range.formatAsString(), settings.fields));
    }

    private PackagePart cachePart(PackagePart pivot, String id) {
        PackagePart registered = registeredCaches.get(id);
        if (registered != null) {
            return registered;
        }
        try {
            for (PackageRelationship relation : pivot.getRelationships()) {
                if (internal(relation, CACHE)) {
                    return related(pivot, relation);
                }
            }
        } catch (InvalidFormatException invalid) {
            return null;
        }
        return null;
    }

    private WorkbookPivotCache readCache(PackagePart part) throws IOException {
        if (part == null) {
            return WorkbookPivotCache.EMPTY;
        }
        String path = part.getPartName().getName();
        WorkbookPivotCache existing = caches.get(path);
        if (existing != null) {
            return existing;
        }
        Element definition = root(part);
        WorkbookPivotCache cache = definition == null || !CACHE_DEFINITION.equals(definition.getLocalName())
            ? WorkbookPivotCache.EMPTY : new WorkbookPivotCache(definition);
        caches.put(path, cache);
        return cache;
    }

    /** 透视表显示名、范围和已解析的统计配置独立于内部缓存标识。@author WangYunL */
    static final class Table {
        final String name;
        final String sheet;
        final String range;
        final Map<String, String> fields = new LinkedHashMap<>();

        Table(String name, String sheet, String range, Map<String, String> settings) {
            this.name = name;
            this.sheet = sheet;
            this.range = range;
            fields.put("名称", name);
            fields.put("位置", range.isEmpty() ? sheet : sheet + "!" + range);
            fields.putAll(settings);
        }

        String nameKey() {
            return name.toLowerCase(Locale.ROOT);
        }

        String sheetNameKey() {
            return sheet.toLowerCase(Locale.ROOT) + "\0" + nameKey();
        }

        String locationKey() {
            return range.isEmpty() ? "" : sheet.toLowerCase(Locale.ROOT) + "\0" + range;
        }
    }
}
