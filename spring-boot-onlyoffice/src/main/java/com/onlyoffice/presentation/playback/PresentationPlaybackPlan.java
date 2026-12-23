package com.onlyoffice.presentation.playback;

import com.fasterxml.jackson.databind.JsonNode;

import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.regex.Pattern;

/** 校验放映设置副本请求，拒绝任何未开放的属性。@author WangYunL */
public final class PresentationPlaybackPlan {
    private static final Pattern REVISION = Pattern.compile("[0-9a-f]{64}");
    final String revision;
    final Map<String, Boolean> changes;
    final PresentationPlaybackScope.Choice scope;
    final PresentationCustomSequence newShow;

    private PresentationPlaybackPlan(String revision, Map<String, Boolean> changes, PresentationPlaybackScope.Choice scope,
                                     PresentationCustomSequence newShow) {
        this.revision = revision;
        this.changes = changes;
        this.scope = scope;
        this.newShow = newShow;
    }

    public static PresentationPlaybackPlan read(JsonNode request) {
        String revision = request.path("revision").asText("");
        JsonNode settings = request.path("changes");
        JsonNode selection = request.path("scope");
        JsonNode newShow = request.path("newShow");
        boolean changeScope = !selection.isMissingNode();
        boolean createShow = !newShow.isMissingNode();
        if (!REVISION.matcher(revision).matches() || !validRequest(settings, changeScope, createShow)) {
            throw invalid();
        }
        Map<String, Boolean> changes = new LinkedHashMap<>(PresentationPlaybackPackage.PlaybackOptions.values().length);
        for (PresentationPlaybackPackage.PlaybackOptions option : PresentationPlaybackPackage.PlaybackOptions.values()) {
            JsonNode value = settings.path(option.attribute);
            if (value.isBoolean()) {
                changes.put(option.attribute, value.booleanValue());
            }
        }
        if (changes.size() != settings.size()) {
            throw invalid();
        }
        PresentationPlaybackScope.Choice scope = changeScope ? PresentationPlaybackScope.read(selection) : null;
        return new PresentationPlaybackPlan(revision, changes, scope, createShow ? PresentationCustomSequence.read(newShow) : null);
    }

    /** 允许只修改放映范围，原来的开关请求仍按相同规则验证。@author WangYunL */
    private static boolean validRequest(JsonNode settings, boolean scope, boolean newShow) {
        if (scope && newShow) {
            return false;
        }
        boolean hasScope = scope || newShow;
        return settings.isObject() ? !settings.isEmpty() || hasScope : settings.isMissingNode() && hasScope;
    }

    private static ResponseStatusException invalid() {
        return new ResponseStatusException(HttpStatus.BAD_REQUEST, "请核对文件版本，并选择有效的放映设置");
    }
}
