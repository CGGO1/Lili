package com.lili.rag.assistant.support;

/**
 * Chat media item carried by user messages.
 *
 * @param kind media kind: image | video | file
 * @param url  proxy URL (e.g. /api/files/...) or base64 data URL
 */
public record ChatMedia(String kind, String url) {

    public ChatMedia {
        kind = kind == null || kind.isBlank() ? "image" : kind.trim().toLowerCase();
        url = url == null ? "" : url.trim();
    }

    public static ChatMedia image(String url) {
        return new ChatMedia("image", url);
    }

    public static ChatMedia video(String url) {
        return new ChatMedia("video", url);
    }

    public static ChatMedia file(String url) {
        return new ChatMedia("file", url);
    }

    public boolean isImage() {
        return "image".equals(kind);
    }

    public boolean isVideo() {
        return "video".equals(kind);
    }

    public boolean isFile() {
        return "file".equals(kind);
    }
}
