import { type PointerEvent, useEffect, useRef, useState } from 'react';
import { Loader2, RotateCcw, RotateCw, X, ZoomIn, ZoomOut } from 'lucide-react';

interface AvatarCropModalProps {
  file: File | null;
  onClose: () => void;
  onConfirm: (blob: Blob, filename: string) => Promise<void>;
}

const CROP_VIEW_SIZE = 280;
const EXPORT_SIZE = 256;

export function AvatarCropModal({ file, onClose, onConfirm }: AvatarCropModalProps) {
  const [imageEl, setImageEl] = useState<HTMLImageElement | null>(null);
  const [objectUrl, setObjectUrl] = useState<string | null>(null);
  const [zoom, setZoom] = useState(1);
  const [rotation, setRotation] = useState(0); // 0, 90, 180, 270
  const [offset, setOffset] = useState({ x: 0, y: 0 });
  const [dragging, setDragging] = useState(false);
  const [saving, setSaving] = useState(false);
  const [loadError, setLoadError] = useState('');

  const dragStartRef = useRef<{ x: number; y: number; ox: number; oy: number } | null>(null);
  const canvasRef = useRef<HTMLCanvasElement | null>(null);

  useEffect(() => {
    if (!file) {
      setImageEl(null);
      setObjectUrl(null);
      setZoom(1);
      setRotation(0);
      setOffset({ x: 0, y: 0 });
      setLoadError('');
      return;
    }

    const url = URL.createObjectURL(file);
    setObjectUrl(url);
    setZoom(1);
    setRotation(0);
    setOffset({ x: 0, y: 0 });
    setLoadError('');

    const img = new Image();
    img.onload = () => setImageEl(img);
    img.onerror = () => {
      setImageEl(null);
      setLoadError('Không thể đọc tệp ảnh này. Vui lòng chọn ảnh PNG, JPG hoặc WebP hợp lệ.');
    };
    img.src = url;

    return () => {
      URL.revokeObjectURL(url);
    };
  }, [file]);

  const drawToCanvas = (
    canvas: HTMLCanvasElement,
    img: HTMLImageElement,
    targetSize: number,
    curZoom: number,
    curRotation: number,
    curOffset: { x: number; y: number },
  ) => {
    const ctx = canvas.getContext('2d');
    if (!ctx) return;

    canvas.width = targetSize;
    canvas.height = targetSize;
    ctx.clearRect(0, 0, targetSize, targetSize);

    const scaleRatio = targetSize / CROP_VIEW_SIZE;
    const isQuarter = curRotation % 180 !== 0;
    const naturalW = isQuarter ? img.naturalHeight : img.naturalWidth;
    const naturalH = isQuarter ? img.naturalWidth : img.naturalHeight;
    const baseScale = Math.max(targetSize / naturalW, targetSize / naturalH);
    const drawScale = baseScale * curZoom;

    ctx.save();
    ctx.translate(
      targetSize / 2 + curOffset.x * scaleRatio,
      targetSize / 2 + curOffset.y * scaleRatio,
    );
    ctx.rotate((curRotation * Math.PI) / 180);
    ctx.imageSmoothingEnabled = true;
    ctx.imageSmoothingQuality = 'high';
    ctx.drawImage(
      img,
      (-img.naturalWidth * drawScale) / 2,
      (-img.naturalHeight * drawScale) / 2,
      img.naturalWidth * drawScale,
      img.naturalHeight * drawScale,
    );
    ctx.restore();
  };

  useEffect(() => {
    if (!canvasRef.current || !imageEl) return;
    drawToCanvas(canvasRef.current, imageEl, CROP_VIEW_SIZE, zoom, rotation, offset);
  }, [imageEl, zoom, rotation, offset]);

  if (!file || !objectUrl) return null;

  const clampOffset = (ox: number, oy: number, curZoom: number, curRotation: number) => {
    if (!imageEl) return { x: ox, y: oy };
    const isQuarter = curRotation % 180 !== 0;
    const nw = isQuarter ? imageEl.naturalHeight : imageEl.naturalWidth;
    const nh = isQuarter ? imageEl.naturalWidth : imageEl.naturalHeight;
    const baseScale = Math.max(CROP_VIEW_SIZE / nw, CROP_VIEW_SIZE / nh);
    const drawnW = nw * baseScale * curZoom;
    const drawnH = nh * baseScale * curZoom;
    const maxX = Math.max(0, (drawnW - CROP_VIEW_SIZE) / 2);
    const maxY = Math.max(0, (drawnH - CROP_VIEW_SIZE) / 2);
    return {
      x: Math.max(-maxX, Math.min(maxX, ox)),
      y: Math.max(-maxY, Math.min(maxY, oy)),
    };
  };

  const handlePointerDown = (e: PointerEvent<HTMLDivElement>) => {
    if (!imageEl) return;
    e.currentTarget.setPointerCapture(e.pointerId);
    setDragging(true);
    dragStartRef.current = { x: e.clientX, y: e.clientY, ox: offset.x, oy: offset.y };
  };

  const handlePointerMove = (e: PointerEvent<HTMLDivElement>) => {
    if (!dragging || !dragStartRef.current) return;
    const dx = e.clientX - dragStartRef.current.x;
    const dy = e.clientY - dragStartRef.current.y;
    setOffset(clampOffset(dragStartRef.current.ox + dx, dragStartRef.current.oy + dy, zoom, rotation));
  };

  const handlePointerUp = () => {
    setDragging(false);
    dragStartRef.current = null;
  };

  const handleZoomChange = (nextZoom: number) => {
    setZoom(nextZoom);
    setOffset((prev) => clampOffset(prev.x, prev.y, nextZoom, rotation));
  };

  const handleRotate = () => {
    const nextRot = (rotation + 90) % 360;
    setRotation(nextRot);
    setOffset((prev) => clampOffset(prev.x, prev.y, zoom, nextRot));
  };

  const handleReset = () => {
    setZoom(1);
    setRotation(0);
    setOffset({ x: 0, y: 0 });
  };

  const handleSave = async () => {
    if (!imageEl) return;
    setSaving(true);
    try {
      const exportCanvas = document.createElement('canvas');
      drawToCanvas(exportCanvas, imageEl, EXPORT_SIZE, zoom, rotation, offset);
      // Xuất PNG nếu nguồn có khả năng trong suốt (PNG/WebP/GIF), còn lại JPEG chất lượng cao
      const preserveAlpha = file.type === 'image/png' || file.type === 'image/webp' || file.type === 'image/gif';
      const mime = preserveAlpha ? 'image/png' : 'image/jpeg';
      const filename = preserveAlpha ? 'avatar.png' : 'avatar.jpg';

      const blob = await new Promise<Blob | null>((resolve) =>
        exportCanvas.toBlob(resolve, mime, preserveAlpha ? undefined : 0.92),
      );
      if (!blob) {
        throw new Error('Không thể xuất ảnh đã cắt');
      }
      await onConfirm(blob, filename);
      onClose();
    } finally {
      setSaving(false);
    }
  };

  return (
    <div
      className="fixed inset-0 z-50 flex items-center justify-center bg-black/60 p-4 backdrop-blur-xs"
      role="dialog"
      aria-modal="true"
      aria-label="Cắt ảnh đại diện"
    >
      <div className="w-full max-w-sm rounded-2xl border border-border bg-surface p-5 shadow-2xl">
        <div className="mb-4 flex items-center justify-between">
          <div>
            <h2 className="text-base font-semibold">Cắt ảnh đại diện</h2>
            <p className="text-xs text-muted">Kéo để căn chỉnh, cuộn thanh trượt để phóng to.</p>
          </div>
          <button
            type="button"
            onClick={onClose}
            disabled={saving}
            className="flex h-8 w-8 items-center justify-center rounded-lg text-muted hover:bg-surface-2 hover:text-fg"
            aria-label="Đóng"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        {loadError ? (
          <div className="rounded-xl border border-danger/30 bg-danger/10 p-4 text-xs text-danger">
            {loadError}
          </div>
        ) : (
          <>
            <div className="flex justify-center">
              <div
                onPointerDown={handlePointerDown}
                onPointerMove={handlePointerMove}
                onPointerUp={handlePointerUp}
                onPointerCancel={handlePointerUp}
                className={`relative select-none overflow-hidden rounded-2xl border border-border bg-slate-900 touch-none ${
                  dragging ? 'cursor-grabbing' : 'cursor-grab'
                }`}
                style={{ width: CROP_VIEW_SIZE, height: CROP_VIEW_SIZE }}
              >
                <canvas
                  ref={canvasRef}
                  className="block h-full w-full"
                  style={{ width: CROP_VIEW_SIZE, height: CROP_VIEW_SIZE }}
                />
                {/* Overlay vòng tròn minh họa vùng hiển thị avatar */}
                <div
                  className="pointer-events-none absolute inset-0 rounded-full ring-[999px] ring-black/45"
                  style={{ boxShadow: 'inset 0 0 0 2px rgba(255,255,255,0.85)' }}
                />
                {!imageEl && (
                  <div className="absolute inset-0 flex items-center justify-center bg-slate-900/70 text-white">
                    <Loader2 className="h-5 w-5 animate-spin" />
                  </div>
                )}
              </div>
            </div>

            <div className="mt-4 space-y-3">
              <div className="flex items-center gap-2.5">
                <ZoomOut className="h-4 w-4 shrink-0 text-muted" />
                <input
                  type="range"
                  min={1}
                  max={3}
                  step={0.01}
                  value={zoom}
                  onChange={(e) => handleZoomChange(Number(e.target.value))}
                  aria-label="Phóng to thu nhỏ"
                  className="h-1.5 flex-1 cursor-pointer accent-primary"
                />
                <ZoomIn className="h-4 w-4 shrink-0 text-muted" />
                <span className="w-10 text-right text-xs font-medium text-muted">
                  {zoom.toFixed(1)}x
                </span>
              </div>

              <div className="flex items-center justify-center gap-2">
                <button
                  type="button"
                  onClick={handleRotate}
                  className="inline-flex items-center gap-1.5 rounded-lg border border-border bg-bg px-3 py-1.5 text-xs font-medium text-fg hover:bg-surface-2"
                >
                  <RotateCw className="h-3.5 w-3.5" /> Xoay 90°
                </button>
                <button
                  type="button"
                  onClick={handleReset}
                  className="inline-flex items-center gap-1.5 rounded-lg border border-border bg-bg px-3 py-1.5 text-xs font-medium text-muted hover:bg-surface-2 hover:text-fg"
                >
                  <RotateCcw className="h-3.5 w-3.5" /> Đặt lại
                </button>
              </div>
            </div>
          </>
        )}

        <div className="mt-5 flex items-center justify-end gap-2">
          <button
            type="button"
            onClick={onClose}
            disabled={saving}
            className="rounded-xl border border-border bg-bg px-4 py-2 text-xs font-semibold text-fg hover:bg-surface-2 disabled:opacity-50"
          >
            Hủy
          </button>
          {!loadError && (
            <button
              type="button"
              onClick={handleSave}
              disabled={!imageEl || saving}
              className="inline-flex items-center gap-1.5 rounded-xl bg-primary px-4 py-2 text-xs font-semibold text-white transition hover:bg-primary-hover disabled:opacity-60"
            >
              {saving && <Loader2 className="h-3.5 w-3.5 animate-spin" />}
              Lưu ảnh đại diện
            </button>
          )}
        </div>
      </div>
    </div>
  );
}
