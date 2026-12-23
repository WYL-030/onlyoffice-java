package com.onlyoffice.document.view;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.folder.LibraryFolderStore;
import com.onlyoffice.document.storage.LocalDocumentStore;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.time.LocalDate;
import java.time.format.DateTimeParseException;
import java.util.Arrays;
import java.util.List;

/**
 * 统一校验和还原文件库常用视图的筛选条件，文件大小以整数字节保存。
 *
 * @author WangYunL
 * @since 2026-12-19
 */
final class LibrarySavedViewSettings {
    private static final String RECENT = "recent";
    private static final int ISO_DATE_LENGTH = 10;
    private static final long MAX_SAFE_BYTES = 9_007_199_254_740_991L;
    private static final List<String> CATEGORIES = Arrays.asList("all", "word", "sheet", "slides", "pdf", "image");
    private static final List<String> VIEWS = Arrays.asList("all", "favorites", RECENT);
    private static final List<String> SORTS = Arrays.asList(RECENT, "updated-desc", "updated-asc", "name-asc", "name-desc", "size-desc", "size-asc");
    public final String query;
    public final String category;
    public final String view;
    public final String sort;
    public final String folder;
    public final String tag;
    public final List<String> tags;
    public final String tagMode;
    public final String updatedFrom;
    public final String updatedTo;
    public final Long sizeMinBytes;
    public final Long sizeMaxBytes;

    /**
     * 将请求或历史 JSON 解析为一组已校验的视图条件，并核对日期及大小区间。
     *
     * @param node 视图的筛选配置
     * @throws ResponseStatusException 配置无效或上下限颠倒时返回 HTTP 400
     * @author WangYunL
     * @since 2026-12-19
     */
    private LibrarySavedViewSettings(JsonNode node) {
        query = text(node.path("query"), LocalDocumentStore.MAX_FILENAME_LENGTH);
        category = option(node.path("category"), CATEGORIES);
        view = option(node.path("view"), VIEWS);
        sort = option(node.path("sort"), SORTS);
        folder = text(node.path("folder"), 36);
        LibrarySavedViewTags tagFilter = LibrarySavedViewTags.read(node);
        tags = tagFilter.ids;
        tagMode = tagFilter.mode;
        tag = tags.size() == 1 ? tags.get(0) : "";
        updatedFrom = date(node.path("updatedFrom"));
        updatedTo = date(node.path("updatedTo"));
        boolean boundedDates = !updatedFrom.isEmpty() && !updatedTo.isEmpty();
        if (boundedDates && updatedFrom.compareTo(updatedTo) > 0) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "结束日期须等于或晚于起始日期");
        }
        sizeMinBytes = sizeBound(node.path("sizeMinBytes"));
        sizeMaxBytes = sizeBound(node.path("sizeMaxBytes"));
        if (sizeMinBytes != null && sizeMaxBytes != null && sizeMinBytes > sizeMaxBytes) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "文件大小上限须大于或等于下限");
        }
        if (!validFolder(folder)) {
            throw invalid();
        }
        if (RECENT.equals(sort) && !RECENT.equals(view)) {
            throw invalid();
        }
    }

    /**
     * 在写入新视图和读取旧视图时执行同一套校验。
     *
     * @param node 视图的筛选配置
     * @return 可供存储或展示的筛选条件
     * @author WangYunL
     * @since 2026-12-19
     */
    static LibrarySavedViewSettings read(JsonNode node) {
        return new LibrarySavedViewSettings(node);
    }

    /**
     * 读取浏览器可精确表示的非负整数字节，保留零值和旧视图的无边界语义。
     *
     * @param node 文件大小下限或上限
     * @return 字节数，字段缺失或为 JSON null 时返回 null
     * @throws ResponseStatusException 非整数字节或数值越界时返回 HTTP 400
     * @author WangYunL
     * @since 2026-12-19
     */
    private static Long sizeBound(JsonNode node) {
        if (node.isMissingNode() || node.isNull()) {
            return null;
        }
        if (!node.isIntegralNumber() || !node.canConvertToLong() || node.longValue() < 0 || node.longValue() > MAX_SAFE_BYTES) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "文件大小须为 0 至 9007199254740991 之间的整数字节");
        }
        return node.longValue();
    }

    /**
     * 检查更新时间边界并兼容缺少日期字段的旧视图。
     *
     * @param node 日期条件
     * @return ISO 日期文本，无边界时返回空字符串
     * @author WangYunL
     * @since 2026-12-19
     */
    private static String date(JsonNode node) {
        boolean blank = node.isTextual() && node.textValue().isEmpty();
        if (node.isMissingNode() || blank) {
            return "";
        }
        String value = node.asText();
        if (!node.isTextual() || value.length() != ISO_DATE_LENGTH) {
            throw invalidDate();
        }
        try {
            LocalDate date = LocalDate.parse(value);
            if (date.getYear() < 1) {
                throw invalidDate();
            }
            return date.toString();
        } catch (DateTimeParseException failure) {
            throw invalidDate();
        }
    }

    /**
     * 构造更新时间格式错误的提示。
     *
     * @return 日期无效的 HTTP 400 异常
     * @author WangYunL
     * @since 2026-12-19
     */
    private static ResponseStatusException invalidDate() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "请输入有效的更新时间日期");
    }

    /**
     * 校验文本长度、类型和控制字符并去除首尾空白。
     *
     * @param node 原始文本节点
     * @param limit 允许的最大文本长度
     * @return 已去除首尾空白的文本
     * @author WangYunL
     * @since 2026-12-19
     */
    static String text(JsonNode node, int limit) {
        if (!node.isTextual() || node.textValue().length() > limit || node.textValue().codePoints().anyMatch(Character::isISOControl)) {
            throw invalid();
        }
        return node.textValue().trim();
    }

    /**
     * 按允许列表检查视图选项。
     *
     * @param node 选项节点
     * @param valid 当前字段支持的值
     * @return 已校验的选项文本
     * @author WangYunL
     * @since 2026-12-19
     */
    private static String option(JsonNode node, List<String> valid) {
        String value = node.asText();
        if (!node.isTextual() || !valid.contains(value)) {
            throw invalid();
        }
        return value;
    }

    /**
     * 判断目录是否为所有位置、根目录或合法的文件夹标识。
     *
     * @param folder 目录条件
     * @return 可识别的目录条件返回 true
     * @author WangYunL
     * @since 2026-12-19
     */
    private static boolean validFolder(String folder) {
        return "*".equals(folder) || LibraryFolderStore.ROOT.equals(folder) || LocalDocumentStore.validId(folder);
    }

    /**
     * 构造视图名称或筛选条件错误的提示。
     *
     * @return 视图配置无效的 HTTP 400 异常
     * @author WangYunL
     * @since 2026-12-19
     */
    private static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "视图名称或筛选条件无效");
    }
}
