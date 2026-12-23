package com.onlyoffice.presentation.playback;

import com.onlyoffice.presentation.slide.PresentationShowSettings;
import com.onlyoffice.presentation.slide.PresentationSlideMap;
import com.onlyoffice.presentation.slide.PresentationSlideTransition;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.List;

/** 按保存的放映范围列出源页及换片配置。@author WangYunL */
public final class PresentationTimingReport {
    private static final String RANGE = "range";
    private static final String CUSTOM = "custom";
    public final PresentationShowSettings settings;
    public final List<Slide> slides = new ArrayList<>();
    public final int sourceSlides;
    public final int excludedSlides;
    public final long activeDelayTotal;
    public final String revision;

    public PresentationTimingReport(PresentationSlideMap mapping, String revision) {
        this.revision = revision;
        settings = mapping.showSettings;
        sourceSlides = mapping.count;
        BitSet shown = new BitSet(sourceSlides);
        long sum = 0;
        for (int source : order(settings, sourceSlides)) {
            int index = source - 1;
            if (mapping.hiddenSlides.get(index)) {
                continue;
            }
            shown.set(index);
            PresentationSlideTransition transition = mapping.transitions.get(index);
            Slide slide = new Slide(slides.size() + 1, source, mapping.inspection.get(index).title, transition, settings);
            slides.add(slide);
            if (slide.activeDelay != null) {
                sum += slide.activeDelay;
            }
        }
        excludedSlides = sourceSlides - shown.cardinality();
        activeDelayTotal = sum;
    }

    /** 自定义放映可重复使用同一源页，保留其出现次序。@author WangYunL */
    private static List<Integer> order(PresentationShowSettings settings, int count) {
        PresentationShowSettings.Scope scope = settings == null ? PresentationShowSettings.Scope.unknown() : settings.scope;
        if (CUSTOM.equals(scope.kind)) {
            return scope.slides;
        }
        int first = RANGE.equals(scope.kind) ? scope.start : 1;
        int last = RANGE.equals(scope.kind) ? scope.end : count;
        List<Integer> order = new ArrayList<>(last - first + 1);
        for (int page = first; page <= last; page++) {
            order.add(page);
        }
        return order;
    }

    /** 同时展示保存的自动延迟与全局开关后的自动延迟。@author WangYunL */
    static final class Slide {
        public final int position;
        public final int source;
        public final String title;
        public final boolean onClick;
        public final Long configuredDelay;
        public final Long activeDelay;
        public final String trigger;

        private Slide(int position, int source, String title, PresentationSlideTransition transition, PresentationShowSettings settings) {
            this.position = position;
            this.source = source;
            this.title = title;
            onClick = transition.onClick;
            configuredDelay = transition.advanceAfter;
            activeDelay = settings != null && settings.useTimings ? configuredDelay : null;
            if (settings == null) {
                trigger = "unknown";
            } else if (activeDelay != null) {
                trigger = onClick ? "both" : "auto";
            } else {
                trigger = onClick ? "click" : "unset";
            }
        }
    }
}
