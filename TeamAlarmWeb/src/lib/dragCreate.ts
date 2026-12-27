import { snapMinutesTo15 } from './calendarLayout';

export interface DragCreateRange {
  start: Date;
  end: Date;
  startMinutes: number;
  endMinutes: number;
}

/**
 * Tính khung giờ kéo-chọn tạo sự kiện trực tiếp trên lưới Ngày/Tuần.
 * Hỗ trợ kéo cả xuống dưới lẫn lên trên, bám bước 15 phút, tối thiểu 15 phút, giới hạn [0, 1440].
 */
export function computeDragCreateRange(
  day: Date,
  anchorMinutes: number,
  currentMinutes: number,
): DragCreateRange {
  const clamp = (m: number) => Math.max(0, Math.min(1440, m));
  const snappedAnchor = clamp(snapMinutesTo15(anchorMinutes));
  const snappedCurrent = clamp(snapMinutesTo15(currentMinutes));

  let startMinutes = Math.min(snappedAnchor, snappedCurrent);
  let endMinutes = Math.max(snappedAnchor, snappedCurrent);

  if (endMinutes - startMinutes < 15) {
    if (snappedCurrent < snappedAnchor && startMinutes >= 15) {
      startMinutes = endMinutes - 15;
    } else if (startMinutes + 15 <= 1440) {
      endMinutes = startMinutes + 15;
    } else {
      startMinutes = 1425;
      endMinutes = 1440;
    }
  }

  const start = new Date(day.getFullYear(), day.getMonth(), day.getDate(), 0, startMinutes, 0, 0);
  const end = new Date(day.getFullYear(), day.getMonth(), day.getDate(), 0, endMinutes, 0, 0);
  return { start, end, startMinutes, endMinutes };
}
