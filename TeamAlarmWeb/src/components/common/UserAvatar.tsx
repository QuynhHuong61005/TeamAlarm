import { useEffect, useState } from 'react';
import { useAppStore } from '../../store/useAppStore';
import { getInitials } from '../../lib/dateUtils';

export type UserAvatarSize = 'xs' | 'sm' | 'md' | 'lg' | 'xl';

const SIZE_CLASSES: Record<UserAvatarSize, { box: string; text: string; dot: string }> = {
  xs: { box: 'h-5 w-5', text: 'text-[9px]', dot: 'h-2 w-2 ring-1' },
  sm: { box: 'h-6 w-6', text: 'text-[10px]', dot: 'h-2.5 w-2.5 ring-2' },
  md: { box: 'h-7 w-7', text: 'text-xs', dot: 'h-2.5 w-2.5 ring-2' },
  lg: { box: 'h-9 w-9', text: 'text-xs', dot: 'h-2.5 w-2.5 ring-2' },
  xl: { box: 'h-16 w-16', text: 'text-lg', dot: 'h-3.5 w-3.5 ring-2' },
};

interface UserAvatarProps {
  userId?: number | null;
  avatarUrl?: string | null;
  name?: string | null;
  size?: UserAvatarSize;
  className?: string;
  showOnline?: boolean;
  online?: boolean;
  onlineTitle?: string;
}

export function UserAvatar({
  userId,
  avatarUrl,
  name,
  size = 'md',
  className = '',
  showOnline = false,
  online = false,
  onlineTitle,
}: UserAvatarProps) {
  const override = useAppStore((s) =>
    userId != null ? s.userProfileOverrides.get(Number(userId)) : undefined,
  );

  const effectiveUrl = override !== undefined ? override.avatarUrl : (avatarUrl ?? null);
  const effectiveName = override?.fullName || name || '';
  const [imgError, setImgError] = useState(false);

  useEffect(() => {
    setImgError(false);
  }, [effectiveUrl]);

  const s = SIZE_CLASSES[size];
  const showImage = Boolean(effectiveUrl) && !imgError;

  return (
    <span className={`relative inline-flex shrink-0 ${s.box} ${className}`}>
      {showImage ? (
        <img
          src={effectiveUrl!}
          alt={effectiveName || 'Avatar'}
          onError={() => setImgError(true)}
          className={`${s.box} rounded-full object-cover ring-1 ring-border/70`}
        />
      ) : (
        <span
          className={`flex ${s.box} items-center justify-center rounded-full bg-primary/15 font-bold text-primary ${s.text}`}
          aria-label={effectiveName || 'Avatar'}
        >
          {getInitials(effectiveName)}
        </span>
      )}
      {showOnline && (
        <span
          className={`absolute -bottom-0.5 -right-0.5 rounded-full ring-surface ${s.dot} ${
            online ? 'bg-success' : 'bg-muted/40'
          }`}
          title={onlineTitle ?? (online ? 'Đang trực tuyến' : 'Ngoại tuyến')}
        />
      )}
    </span>
  );
}
