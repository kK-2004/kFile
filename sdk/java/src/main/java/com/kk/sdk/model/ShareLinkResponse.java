package com.kk.sdk.model;

/** 内容中心分享页链接响应；expireAt 为毫秒时间戳，永久为 null。 */
public record ShareLinkResponse(String code, String url, Long expireAt) {}
