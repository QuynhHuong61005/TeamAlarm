import { useEffect, useRef, useState } from 'react';
import { Loader2, Sparkles, X } from 'lucide-react';
import type { AiParseEventResponse } from '../../types/api';
import { apiClient, ApiRequestError } from '../../lib/apiClient';
import { getBrowserTimeZone } from '../../lib/aiDraftMapper';

const MAX_PROMPT_LEN = 500;

const EXAMPLE_PROMPTS = [
  'Họp nhóm thứ 5 19h–21h ở B204, nhắc trước 30 phút',
  'Nộp báo cáo đồ án tối mai lúc 22h, nhắc trước 1 giờ',
  'Ôn thi cuối kỳ sáng chủ nhật 8h30 tại thư viện',
];

interface AiQuickCreateModalProps {
  open: boolean;
  onClose: () => void;
  onParsed: (result: AiParseEventResponse, prompt: string) => void;
  onManualCreate: () => void;
}

export function AiQuickCreateModal({
  open,
  onClose,
  onParsed,
  onManualCreate,
}: AiQuickCreateModalProps) {
  const [prompt, setPrompt] = useState('');
  const [loading, setLoading] = useState(false);
  const [error, setError] = useState('');
  const textareaRef = useRef<HTMLTextAreaElement>(null);
  const abortRef = useRef<AbortController | null>(null);

  useEffect(() => {
    if (open) {
      setError('');
      setLoading(false);
      window.setTimeout(() => textareaRef.current?.focus(), 40);
    } else {
      abortRef.current?.abort();
      abortRef.current = null;
    }
  }, [open]);

  useEffect(() => {
    return () => {
      abortRef.current?.abort();
    };
  }, []);

  if (!open) return null;

  const handleClose = () => {
    abortRef.current?.abort();
    abortRef.current = null;
    setLoading(false);
    onClose();
  };

  const handleSubmit = async () => {
    const trimmed = prompt.trim();
    if (!trimmed) {
      setError('Vui lòng nhập mô tả lịch hẹn bằng tiếng Việt.');
      return;
    }
    if (loading) return;

    abortRef.current?.abort();
    const controller = new AbortController();
    abortRef.current = controller;

    setError('');
    setLoading(true);
    try {
      const result = await apiClient.parseEventWithAi(
        {
          prompt: trimmed,
          mode: 'CREATE',
          timezone: getBrowserTimeZone(),
          currentDraft: null,
        },
        controller.signal,
      );
      if (abortRef.current !== controller) return;
      setPrompt('');
      onParsed(result, trimmed);
    } catch (err) {
      if (controller.signal.aborted) return;
      if (err instanceof ApiRequestError) {
        setError(err.message);
      } else {
        setError('Không thể phân tích câu lệnh lúc này. Bạn có thể thử lại hoặc tạo thủ công.');
      }
    } finally {
      if (abortRef.current === controller) {
        abortRef.current = null;
        setLoading(false);
      }
    }
  };

  return (
    <div className="fixed inset-0 z-50 flex items-end justify-center p-0 sm:items-center sm:p-4">
      <div className="fixed inset-0 bg-black/45 backdrop-blur-[1px]" onClick={handleClose} />
      <div
        role="dialog"
        aria-modal="true"
        aria-label="Tạo nhanh lịch bằng AI"
        className="relative z-10 w-full max-w-lg overflow-hidden rounded-t-2xl border border-border bg-surface shadow-2xl sm:rounded-2xl"
      >
        <div className="flex items-start justify-between border-b border-border px-5 py-4">
          <div className="flex items-center gap-2.5">
            <span className="flex h-8 w-8 items-center justify-center rounded-xl bg-primary/15 text-primary">
              <Sparkles className="h-4 w-4" />
            </span>
            <div>
              <h2 className="text-base font-semibold">Tạo nhanh bằng AI</h2>
              <p className="text-xs text-muted">
                Mô tả tự nhiên bằng tiếng Việt — AI sẽ điền sẵn form để bạn kiểm tra trước khi lưu.
              </p>
            </div>
          </div>
          <button
            type="button"
            onClick={handleClose}
            className="flex h-8 w-8 items-center justify-center rounded-lg text-muted hover:bg-surface-2 hover:text-fg"
            aria-label="Đóng"
          >
            <X className="h-4 w-4" />
          </button>
        </div>

        <div className="space-y-4 px-5 py-4">
          <div>
            <textarea
              ref={textareaRef}
              rows={3}
              maxLength={MAX_PROMPT_LEN}
              disabled={loading}
              value={prompt}
              onChange={(e) => setPrompt(e.target.value)}
              onKeyDown={(e) => {
                if (e.key === 'Enter' && !e.shiftKey) {
                  e.preventDefault();
                  void handleSubmit();
                } else if (e.key === 'Escape') {
                  e.preventDefault();
                  handleClose();
                }
              }}
              placeholder='Ví dụ: "Họp nhóm Mạng thứ 5 lúc 19h ở B204, nhắc trước 15 phút"'
              className="w-full resize-none rounded-xl border border-border bg-bg px-3.5 py-2.5 text-sm outline-none focus:border-primary focus:ring-2 focus:ring-primary/20 disabled:opacity-70"
            />
            <div className="mt-1 flex items-center justify-between text-[11px] text-muted">
              <span>Nhấn Enter để phân tích • Shift+Enter xuống dòng</span>
              <span>
                {prompt.length}/{MAX_PROMPT_LEN}
              </span>
            </div>
          </div>

          <div>
            <div className="mb-1.5 text-[11px] font-semibold uppercase tracking-wider text-muted">
              Câu mẫu bấm nhanh
            </div>
            <div className="flex flex-wrap gap-1.5">
              {EXAMPLE_PROMPTS.map((sample) => (
                <button
                  key={sample}
                  type="button"
                  disabled={loading}
                  onClick={() => {
                    setPrompt(sample);
                    setError('');
                    textareaRef.current?.focus();
                  }}
                  className="rounded-lg border border-border bg-bg px-2.5 py-1.5 text-left text-xs text-fg transition hover:border-primary/50 hover:bg-primary/5 disabled:opacity-60"
                >
                  {sample}
                </button>
              ))}
            </div>
          </div>

          {error && (
            <div className="flex flex-col gap-2 rounded-xl border border-danger/30 bg-danger/10 px-3.5 py-2.5 text-xs text-danger sm:flex-row sm:items-center sm:justify-between">
              <span>{error}</span>
              <button
                type="button"
                onClick={() => {
                  handleClose();
                  onManualCreate();
                }}
                className="shrink-0 rounded-lg border border-danger/40 bg-surface px-2.5 py-1 font-semibold text-fg transition hover:bg-surface-2"
              >
                Tạo thủ công
              </button>
            </div>
          )}

          <div className="flex items-center justify-between border-t border-border pt-3">
            <button
              type="button"
              onClick={() => {
                handleClose();
                onManualCreate();
              }}
              className="text-xs font-medium text-muted hover:text-fg hover:underline"
            >
              Chuyển sang form thủ công
            </button>

            <div className="flex items-center gap-2">
              <button
                type="button"
                onClick={handleClose}
                className="rounded-lg border border-border px-3.5 py-2 text-xs font-medium text-fg transition hover:bg-surface-2"
              >
                Hủy
              </button>
              <button
                type="button"
                disabled={loading || !prompt.trim()}
                onClick={() => void handleSubmit()}
                className="inline-flex items-center gap-1.5 rounded-lg bg-primary px-4 py-2 text-xs font-semibold text-white transition hover:bg-primary-hover disabled:opacity-60"
              >
                {loading ? (
                  <>
                    <Loader2 className="h-3.5 w-3.5 animate-spin" />
                    Đang phân tích...
                  </>
                ) : (
                  <>
                    <Sparkles className="h-3.5 w-3.5" />
                    Phân tích &amp; xem trước
                  </>
                )}
              </button>
            </div>
          </div>
        </div>
      </div>
    </div>
  );
}
