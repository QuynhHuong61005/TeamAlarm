package com.mycompany.teamalarm.model;

import java.time.OffsetDateTime;

/**
 * Ảnh đại diện đã chuẩn hóa (256x256) lưu trực tiếp trong bảng user_avatars của PostgreSQL.
 */
public class UserAvatar {

    private Long userId;
    private String contentType;
    private byte[] imageData;
    private int sizeBytes;
    private String etag;
    private OffsetDateTime updatedAt;

    public UserAvatar() {
    }

    public UserAvatar(Long userId, String contentType, byte[] imageData, String etag) {
        this.userId = userId;
        this.contentType = contentType;
        this.imageData = imageData;
        this.sizeBytes = (imageData != null) ? imageData.length : 0;
        this.etag = etag;
    }

    public Long getUserId() {
        return userId;
    }

    public void setUserId(Long userId) {
        this.userId = userId;
    }

    public String getContentType() {
        return contentType;
    }

    public void setContentType(String contentType) {
        this.contentType = contentType;
    }

    public byte[] getImageData() {
        return imageData;
    }

    public void setImageData(byte[] imageData) {
        this.imageData = imageData;
    }

    public int getSizeBytes() {
        return sizeBytes;
    }

    public void setSizeBytes(int sizeBytes) {
        this.sizeBytes = sizeBytes;
    }

    public String getEtag() {
        return etag;
    }

    public void setEtag(String etag) {
        this.etag = etag;
    }

    public OffsetDateTime getUpdatedAt() {
        return updatedAt;
    }

    public void setUpdatedAt(OffsetDateTime updatedAt) {
        this.updatedAt = updatedAt;
    }
}
