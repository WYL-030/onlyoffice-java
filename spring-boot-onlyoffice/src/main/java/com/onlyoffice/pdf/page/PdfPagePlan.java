package com.onlyoffice.pdf.page;

import com.fasterxml.jackson.databind.JsonNode;
import com.onlyoffice.document.version.DocumentRevisionArchive;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/** 解析 PDF 页面清单并限制一次组装的页数。@author WangYunL */
public final class PdfPagePlan {
    static final int MAX_GROUPS = 20;
    public static final int MAX_PAGES = 300;
    private static final int MAX_RANGE_LENGTH = 400;
    private static final int MAX_EXTRACT_RANGE_LENGTH = MAX_PAGES * 8 - 1;
    private static final int MAX_PART_TITLE_LENGTH = 320;
    private static final int UUID_LENGTH = 36;
    private static final int QUARTER_TURN = 90;
    static final int FULL_TURN = 360;
    private static final String ID = "id";
    private static final String REVISION = "revision";
    private static final String RANGE = "range";
    private static final String ROTATION = "rotation";
    private static final String RANGE_SEPARATOR = "[,，]";
    private static final String INVALID_RANGE = "页码格式无效，可输入 1-3,5、5-3 或 1-9/2";
    private static final Pattern PAGE_RANGE = Pattern.compile(
        "([1-9][0-9]{0,6})(?:\\s*-\\s*([1-9][0-9]{0,6})(?:\\s*/\\s*([1-9][0-9]{0,6}))?)?");

    private PdfPagePlan() {
    }

    /** 合并和拆分共用导航保留选项。@author WangYunL */
    static boolean preserveNavigation(JsonNode request) {
        return flag(request.path("preserveNavigation"), "目录保留选项必须为布尔值");
    }

    /** 页面组目录是合并成品自己的输出选项。@author WangYunL */
    static boolean groupBookmarks(JsonNode request) {
        return flag(request.path("groupBookmarks"), "页面组目录选项必须为布尔值");
    }

    /** 打印目录页只用于合并成品。@author WangYunL */
    static boolean printedContents(JsonNode request) {
        return flag(request.path("printedContents"), "打印目录页选项必须为布尔值");
    }

    /** 合并时可按最终 PDF 的奇数物理页开始各来源组。@author WangYunL */
    static boolean duplexFront(JsonNode request) {
        return flag(request.path("duplexFront"), "双面正面起始选项必须为布尔值");
    }

    private static boolean flag(JsonNode value, String message) {
        if (!value.isMissingNode() && !value.isBoolean()) {
            throw invalid(message);
        }
        return value.asBoolean(false);
    }

    static List<Group> groups(JsonNode request) {
        JsonNode groups = request.path("groups");
        if (!groups.isArray() || groups.isEmpty() || groups.size() > MAX_GROUPS) {
            throw invalid("请选择 1 至 " + MAX_GROUPS + " 个页面组");
        }
        List<Group> plan = new ArrayList<>(groups.size());
        int remaining = MAX_PAGES;
        for (JsonNode row : groups) {
            if (row.has("blank")) {
                Group group = blankGroup(row, remaining);
                plan.add(group);
                remaining -= group.count();
                continue;
            }
            String sourceId = requireUuid(row.path(ID), "来源文件标识无效");
            String revision = row.path(REVISION).asText();
            JsonNode rotation = row.path(ROTATION);
            if (!DocumentRevisionArchive.validDigest(revision)) {
                throw invalid("请重新读取来源 PDF 的页数");
            }
            if (!rotation.isIntegralNumber() || !rotation.canConvertToInt()
                || rotation.intValue() < 0 || rotation.intValue() >= FULL_TURN || rotation.intValue() % QUARTER_TURN != 0) {
                throw invalid("旋转角度须为 0、90、180 或 270");
            }
            List<Integer> pages = parsePages(row.path(RANGE).asText(), remaining);
            remaining -= pages.size();
            plan.add(new Group(sourceId, revision, pages, rotation.intValue(), partTitle(row)));
        }
        return plan;
    }

    /** 空白组不携带来源版本，其页数共用现有整理上限。@author WangYunL */
    private static Group blankGroup(JsonNode row, int remaining) {
        if (row.has(ID) || row.has(REVISION) || row.has(RANGE) || row.has(ROTATION)) {
            throw invalid("空白页组不能同时填写 PDF 来源或选页范围");
        }
        PdfBlankPages blank = PdfBlankPages.read(row.path("blank"));
        if (blank.count > remaining) {
            throw invalid("结果最多包含 " + MAX_PAGES + " 页");
        }
        return new Group(null, null, Collections.emptyList(), 0, partTitle(row), blank);
    }

    /** 可选标题可用于成品页面组目录或拆分条目名称。@author WangYunL */
    private static String partTitle(JsonNode row) {
        JsonNode title = row.path("title");
        if (title.isMissingNode() || title.isNull()) {
            return "";
        }
        if (!title.isTextual() || title.textValue().length() > MAX_PART_TITLE_LENGTH) {
            throw invalid("分组名称须为不超过 " + MAX_PART_TITLE_LENGTH + " 字符的文字");
        }
        return title.textValue();
    }

    static String requireUuid(JsonNode node, String error) {
        String value = node.asText();
        if (node.isTextual() && value.length() == UUID_LENGTH) {
            try {
                if (UUID.fromString(value).toString().equals(value)) {
                    return value;
                }
            } catch (IllegalArgumentException ignored) {
                // 格式无效时统一使用当前字段对应的提示。@author WangYunL
            }
        }
        throw invalid(error);
    }

    /** 间隔页段按起止方向展开，限制的是实际输出页数。@author WangYunL */
    public static List<Integer> parsePages(String value, int remaining) {
        return parsePages(value, remaining, MAX_RANGE_LENGTH);
    }

    /** 查找可能命中零散页面，提取允许列出最多 300 个七位物理页号。@author WangYunL */
    static List<Integer> extractPages(String value) {
        return parsePages(value, MAX_PAGES, MAX_EXTRACT_RANGE_LENGTH);
    }

    private static List<Integer> parsePages(String value, int remaining, int rangeLength) {
        if (value.isEmpty() || value.length() > rangeLength) {
            throw invalid(INVALID_RANGE);
        }
        List<Integer> pages = new ArrayList<>();
        for (String token : value.split(RANGE_SEPARATOR, -1)) {
            Matcher matcher = PAGE_RANGE.matcher(token.trim());
            if (!matcher.matches()) {
                throw invalid(INVALID_RANGE);
            }
            int start = Integer.parseInt(matcher.group(1));
            int end = matcher.group(2) == null ? start : Integer.parseInt(matcher.group(2));
            int interval = matcher.group(3) == null ? 1 : Integer.parseInt(matcher.group(3));
            int distance = Math.abs(end - start);
            if (distance % interval != 0) {
                throw invalid("页码终点须能按指定间隔从起点到达");
            }
            int step = start <= end ? interval : -interval;
            if (distance / interval + 1 > remaining - pages.size()) {
                throw invalid("结果最多包含 " + MAX_PAGES + " 页");
            }
            for (int page = start; page != end + step; page += step) {
                pages.add(page);
            }
        }
        return pages;
    }

    public static ResponseStatusException invalid(String message) {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, message);
    }

    /** 一个页面组保留选择顺序、源版本和相对旋转角度。@author WangYunL */
    static final class Group {
        final String id;
        final String revision;
        final List<Integer> pages;
        final int rotation;
        final String title;
        final PdfBlankPages blank;

        Group(String id, String revision, List<Integer> pages, int rotation, String title) {
            this(id, revision, pages, rotation, title, null);
        }

        Group(String id, String revision, List<Integer> pages, int rotation, String title, PdfBlankPages blank) {
            this.id = id;
            this.revision = revision;
            this.pages = pages;
            this.rotation = rotation;
            this.title = title;
            this.blank = blank;
        }

        int count() {
            return blank == null ? pages.size() : blank.count;
        }

        /** 分块保留原页选择方向及来源旋转和版本。@author WangYunL */
        Group slice(int from, int to) {
            if (from == 0 && to == count()) {
                return this;
            }
            return blank == null ? new Group(id, revision, pages.subList(from, to), rotation, title)
                : new Group(id, revision, pages, rotation, title, blank.withCount(to - from));
        }
    }
}
