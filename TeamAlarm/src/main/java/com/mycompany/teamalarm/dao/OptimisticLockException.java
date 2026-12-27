package com.mycompany.teamalarm.dao;

/**
 * Ngoại lệ ném ra khi cập nhật / hủy lịch bị xung đột phiên bản (Optimistic Locking).
 */
public class OptimisticLockException extends RuntimeException {

    private final Long entityId;
    private final long expectedVersion;
    private final long actualVersion;

    public OptimisticLockException(Long entityId, long expectedVersion, long actualVersion) {
        super(String.format(
                "Xung đột phiên bản trên sự kiện id=%d: phiên bản client gửi là %d nhưng trong CSDL hiện là %d",
                entityId, expectedVersion, actualVersion));
        this.entityId = entityId;
        this.expectedVersion = expectedVersion;
        this.actualVersion = actualVersion;
    }

    public Long getEntityId() {
        return entityId;
    }

    public long getExpectedVersion() {
        return expectedVersion;
    }

    public long getActualVersion() {
        return actualVersion;
    }
}
