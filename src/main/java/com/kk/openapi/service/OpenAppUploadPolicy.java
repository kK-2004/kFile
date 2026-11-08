package com.kk.openapi.service;

import com.kk.openapi.entity.OpenApp;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;

/**
 * 开放应用上传限制，普通直传与分片共用。
 * 拒绝时用 415（类型）/ 413（大小）区分，调用方按状态码处理，不依赖提示原文。
 */
public final class OpenAppUploadPolicy {
    private OpenAppUploadPolicy() {}

    public static void configure(OpenApp app, List<String> types, long maxBytes) {
        if (types == null || types.isEmpty()) throw new IllegalArgumentException("请至少选择一种允许上传的文件类型");
        if (maxBytes <= 0) throw new IllegalArgumentException("上传大小上限必须大于 0");
        List<String> normalized = types.stream().map(type -> type.trim().toLowerCase(Locale.ROOT)).distinct().toList();
        for (String type : normalized) {
            if (!type.equals("*/*") && !type.matches("[a-z0-9!#$&^_.+-]+/(?:[a-z0-9!#$&^_.+-]+|\\*)")) {
                throw new IllegalArgumentException("文件类型必须是 MIME 类型，如 application/pdf、image/* 或 */*");
            }
        }
        String joined = String.join(",", normalized);
        if (joined.length() > 2048) throw new IllegalArgumentException("允许的文件类型过多");
        app.setAllowedContentTypes(joined);
        app.setMaxUploadBytes(maxBytes);
    }

    public static void validateType(OpenApp app, String contentType) {
        String type = contentType.split(";", 2)[0].trim().toLowerCase(Locale.ROOT);
        boolean allowed = Arrays.stream(app.getAllowedContentTypes().split(",")).anyMatch(rule ->
                rule.equals("*/*") || (rule.endsWith("/*") ? type.startsWith(rule.substring(0, rule.length() - 1)) : type.equals(rule)));
        if (!allowed) throw new ResponseStatusException(HttpStatus.UNSUPPORTED_MEDIA_TYPE, "该开放应用不允许上传此文件类型");
    }

    public static boolean allowsSize(OpenApp app, long size) {
        return size > 0 && size <= app.getMaxUploadBytes();
    }

    public static void validateSize(OpenApp app, long size) {
        if (!allowsSize(app, size)) {
            throw new ResponseStatusException(HttpStatus.PAYLOAD_TOO_LARGE, "文件为空或超过该开放应用的上传大小上限");
        }
    }
}
