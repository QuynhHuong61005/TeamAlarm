import {
  type ReactNode,
  useEffect,
  useRef,
  useState,
} from 'react';
import {
  AnimatePresence,
  motion,
  MotionConfig,
  useMotionTemplate,
  useMotionValue,
  useSpring,
} from 'motion/react';
import { useVisualStore } from '../../store/useVisualStore';

export function AppMotionProvider({ children }: { children: ReactNode }) {
  const reducedMotion = useVisualStore((s) => s.reducedMotion);
  const hydrateVisualPrefs = useVisualStore((s) => s.hydrateVisualPrefs);

  useEffect(() => {
    hydrateVisualPrefs();
  }, [hydrateVisualPrefs]);

  return (
    <MotionConfig reducedMotion={reducedMotion ? 'always' : 'user'}>
      {children}
    </MotionConfig>
  );
}

interface TiltCardProps {
  children: ReactNode;
  className?: string;
  glowColor?: string;
  maxTilt?: number;
  disabled?: boolean;
}

export function TiltCard({
  children,
  className = '',
  glowColor = '#3b82f6',
  maxTilt = 4.5,
  disabled = false,
}: TiltCardProps) {
  const reducedMotion = useVisualStore((s) => s.reducedMotion);
  const ref = useRef<HTMLDivElement>(null);
  const [canHover, setCanHover] = useState(false);

  useEffect(() => {
    if (typeof window === 'undefined' || typeof window.matchMedia !== 'function') return;
    setCanHover(window.matchMedia('(hover: hover) and (pointer: fine)').matches);
  }, []);

  const active = !disabled && !reducedMotion && canHover;

  const rx = useMotionValue(0);
  const ry = useMotionValue(0);
  const glowX = useMotionValue(50);
  const glowY = useMotionValue(50);
  const glowOpacity = useMotionValue(0);

  const smoothRx = useSpring(rx, { stiffness: 260, damping: 24, mass: 0.6 });
  const smoothRy = useSpring(ry, { stiffness: 260, damping: 24, mass: 0.6 });
  const smoothGlowOpacity = useSpring(glowOpacity, { stiffness: 200, damping: 25 });

  const spotlight = useMotionTemplate`radial-gradient(360px circle at ${glowX}% ${glowY}%, color-mix(in srgb, ${glowColor} 16%, transparent), transparent 72%)`;

  const handleMove = (e: React.MouseEvent<HTMLDivElement>) => {
    if (!active || !ref.current) return;
    const rect = ref.current.getBoundingClientRect();
    if (rect.width === 0 || rect.height === 0) return;
    const px = (e.clientX - rect.left) / rect.width;
    const py = (e.clientY - rect.top) / rect.height;
    ry.set((px - 0.5) * maxTilt * 2);
    rx.set(-(py - 0.5) * maxTilt * 2);
    glowX.set(px * 100);
    glowY.set(py * 100);
    glowOpacity.set(1);
  };

  const handleLeave = () => {
    rx.set(0);
    ry.set(0);
    glowOpacity.set(0);
  };

  if (!active) {
    return <div className={`relative ${className}`}>{children}</div>;
  }

  return (
    <div style={{ perspective: 1100 }} className="relative">
      <motion.div
        ref={ref}
        onMouseMove={handleMove}
        onMouseLeave={handleLeave}
        style={{
          rotateX: smoothRx,
          rotateY: smoothRy,
          transformStyle: 'preserve-3d',
        }}
        className={`relative will-change-transform ${className}`}
      >
        <motion.div
          aria-hidden="true"
          className="pointer-events-none absolute inset-0 z-10 rounded-[inherit]"
          style={{
            background: spotlight,
            opacity: smoothGlowOpacity,
          }}
        />
        {children}
      </motion.div>
    </div>
  );
}

export function PageTransition({
  children,
  className = '',
}: {
  children: ReactNode;
  className?: string;
}) {
  return (
    <motion.div
      initial={{ opacity: 0, y: 8 }}
      animate={{ opacity: 1, y: 0 }}
      transition={{ duration: 0.24, ease: [0.16, 1, 0.3, 1] }}
      className={className}
    >
      {children}
    </motion.div>
  );
}

const BURST_COLORS = ['#3b82f6', '#6366f1', '#10b981', '#f59e0b', '#06b6d4', '#ec4899'];

const BURST_PARTICLES = Array.from({ length: 14 }, (_, i) => {
  const angle = (i / 14) * Math.PI * 2;
  const dist = 54 + (i % 3) * 26;
  return {
    id: i,
    x: Math.cos(angle) * dist,
    y: Math.sin(angle) * dist - 14,
    rotate: (i % 2 === 0 ? 1 : -1) * (120 + i * 18),
    color: BURST_COLORS[i % BURST_COLORS.length],
    size: i % 3 === 0 ? 8 : 6,
  };
});

export function CelebrationBurst({ triggerKey }: { triggerKey: number }) {
  const reducedMotion = useVisualStore((s) => s.reducedMotion);
  const [visibleKey, setVisibleKey] = useState(0);

  useEffect(() => {
    if (triggerKey <= 0 || reducedMotion) return;
    setVisibleKey(triggerKey);
    const t = window.setTimeout(() => setVisibleKey(0), 950);
    return () => window.clearTimeout(t);
  }, [triggerKey, reducedMotion]);

  return (
    <div
      aria-hidden="true"
      className="pointer-events-none fixed inset-0 z-[90] flex items-center justify-center overflow-hidden"
    >
      <AnimatePresence>
        {visibleKey > 0 && (
          <div key={visibleKey} className="relative h-0 w-0">
            {BURST_PARTICLES.map((p) => (
              <motion.span
                key={p.id}
                initial={{ x: 0, y: 0, scale: 0.4, opacity: 1, rotate: 0 }}
                animate={{
                  x: p.x,
                  y: p.y,
                  scale: 1,
                  opacity: 0,
                  rotate: p.rotate,
                }}
                exit={{ opacity: 0 }}
                transition={{ duration: 0.85, ease: [0.16, 1, 0.3, 1] }}
                className="absolute rounded-[3px]"
                style={{
                  width: p.size,
                  height: p.size * 0.65,
                  backgroundColor: p.color,
                  boxShadow: `0 0 8px ${p.color}66`,
                }}
              />
            ))}
          </div>
        )}
      </AnimatePresence>
    </div>
  );
}
