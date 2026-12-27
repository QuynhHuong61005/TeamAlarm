import { Component, lazy, type ReactNode, Suspense } from 'react';
import { shouldRender3D, useVisualStore } from '../../store/useVisualStore';
import { ChronoOrbitFallback } from './ChronoOrbitFallback';

const LazyChronoOrbitHeroScene = lazy(() => import('./ChronoOrbitHeroScene'));
const LazyFocusOrbitScene = lazy(() => import('./FocusOrbitScene'));
const LazyAlarmOrbitScene = lazy(() => import('./AlarmOrbitScene'));

interface ErrorBoundaryState {
  hasError: boolean;
}

class SceneErrorBoundary extends Component<
  { fallback: ReactNode; children: ReactNode },
  ErrorBoundaryState
> {
  state: ErrorBoundaryState = { hasError: false };

  static getDerivedStateFromError(): ErrorBoundaryState {
    return { hasError: true };
  }

  render() {
    if (this.state.hasError) {
      return this.props.fallback;
    }
    return this.props.children;
  }
}

export interface Spatial3DCanvasProps {
  variant: 'hero' | 'auth' | 'focus' | 'alarm';
  theme: 'light' | 'dark';
  progress?: number;
  status?: 'IDLE' | 'RUNNING' | 'PAUSED' | 'COMPLETED';
  isBreak?: boolean;
  urgent?: boolean;
  className?: string;
}

export function Spatial3DCanvas(props: Spatial3DCanvasProps) {
  const effects3dEnabled = useVisualStore((s) => s.effects3dEnabled);
  const reducedMotion = useVisualStore((s) => s.reducedMotion);
  const webglSupported = useVisualStore((s) => s.webglSupported);

  const canUse3D = shouldRender3D({ effects3dEnabled, reducedMotion, webglSupported });
  const fallback = <ChronoOrbitFallback {...props} />;

  if (!canUse3D) {
    return fallback;
  }

  let sceneNode: ReactNode;
  if (props.variant === 'hero' || props.variant === 'auth') {
    sceneNode = (
      <LazyChronoOrbitHeroScene
        theme={props.theme}
        variant={props.variant}
        className={props.className}
      />
    );
  } else if (props.variant === 'focus') {
    sceneNode = (
      <LazyFocusOrbitScene
        theme={props.theme}
        progress={props.progress ?? 0}
        status={props.status ?? 'IDLE'}
        isBreak={props.isBreak}
        className={props.className}
      />
    );
  } else {
    sceneNode = (
      <LazyAlarmOrbitScene
        theme={props.theme}
        urgent={props.urgent}
        className={props.className}
      />
    );
  }

  return (
    <SceneErrorBoundary fallback={fallback}>
      <Suspense fallback={fallback}>{sceneNode}</Suspense>
    </SceneErrorBoundary>
  );
}
