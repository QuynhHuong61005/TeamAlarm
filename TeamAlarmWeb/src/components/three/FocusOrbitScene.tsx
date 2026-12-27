import { useEffect, useRef } from 'react';
import * as THREE from 'three';
import {
  applyLocalRoomEnvironment,
  createSpatialRenderer,
  disposeSceneResources,
  observeActiveRendering,
} from './sceneUtils';

interface FocusOrbitSceneProps {
  theme: 'light' | 'dark';
  progress: number;
  status: 'IDLE' | 'RUNNING' | 'PAUSED' | 'COMPLETED';
  isBreak?: boolean;
  className?: string;
}

export default function FocusOrbitScene({
  theme,
  progress,
  status,
  isBreak = false,
  className = '',
}: FocusOrbitSceneProps) {
  const containerRef = useRef<HTMLDivElement>(null);
  const stateRef = useRef({ theme, progress, status, isBreak });
  stateRef.current = { theme, progress, status, isBreak };

  useEffect(() => {
    const container = containerRef.current;
    if (!container) return;

    const renderer = createSpatialRenderer(container);
    const scene = new THREE.Scene();
    const disposeEnv = applyLocalRoomEnvironment(renderer, scene, stateRef.current.theme);

    const camera = new THREE.PerspectiveCamera(
      40,
      Math.max(1, container.clientWidth) / Math.max(1, container.clientHeight),
      0.1,
      100,
    );
    camera.position.set(0, 0, 5.4);

    const hemi = new THREE.HemisphereLight('#dbeafe', '#0f172a', 1.0);
    scene.add(hemi);
    const key = new THREE.DirectionalLight('#60a5fa', 2.2);
    key.position.set(3, 4, 5);
    scene.add(key);
    const rim = new THREE.PointLight('#6366f1', 3.0, 10, 1.6);
    rim.position.set(-3, -2, 3);
    scene.add(rim);

    const root = new THREE.Group();
    scene.add(root);

    // Track ring
    const trackMat = new THREE.MeshStandardMaterial({
      color: new THREE.Color('#334155'),
      metalness: 0.5,
      roughness: 0.35,
      transparent: true,
      opacity: 0.32,
    });
    const trackRing = new THREE.Mesh(new THREE.TorusGeometry(1.48, 0.085, 24, 96), trackMat);
    root.add(trackRing);

    // Dynamic progress arc (built as unit segments scaled smoothly via drawRange or rebuilt gently)
    const arcRadius = 1.48;
    const maxSeg = 96;
    let currentArcKey = -1;
    const arcMat = new THREE.MeshPhysicalMaterial({
      color: new THREE.Color('#3b82f6'),
      metalness: 0.35,
      roughness: 0.16,
      clearcoat: 1,
      emissive: new THREE.Color('#2563eb'),
      emissiveIntensity: 0.55,
    });
    const arcMesh = new THREE.Mesh(
      new THREE.TorusGeometry(arcRadius, 0.095, 20, maxSeg, Math.PI * 2),
      arcMat,
    );
    arcMesh.rotation.z = Math.PI / 2;
    root.add(arcMesh);

    // Glass core
    const coreMat = new THREE.MeshPhysicalMaterial({
      color: new THREE.Color('#60a5fa'),
      metalness: 0.1,
      roughness: 0.1,
      transmission: 0.65,
      thickness: 0.9,
      ior: 1.42,
      transparent: true,
      opacity: 0.72,
      emissive: new THREE.Color('#4f46e5'),
      emissiveIntensity: 0.25,
    });
    const core = new THREE.Mesh(new THREE.IcosahedronGeometry(0.76, 4), coreMat);
    root.add(core);

    // Inner orbital wire ring
    const haloMat = new THREE.MeshStandardMaterial({
      color: new THREE.Color('#818cf8'),
      metalness: 0.85,
      roughness: 0.2,
    });
    const halo = new THREE.Mesh(new THREE.TorusGeometry(1.88, 0.018, 12, 96), haloMat);
    halo.rotation.x = Math.PI * 0.38;
    root.add(halo);

    // Orbiting focus particle dot
    const dotMat = new THREE.MeshStandardMaterial({
      color: new THREE.Color('#06b6d4'),
      emissive: new THREE.Color('#06b6d4'),
      emissiveIntensity: 1.1,
    });
    const dot = new THREE.Mesh(new THREE.SphereGeometry(0.085, 16, 16), dotMat);
    root.add(dot);

    const ro = new ResizeObserver(() => {
      const w = Math.max(1, container.clientWidth);
      const h = Math.max(1, container.clientHeight);
      camera.aspect = w / h;
      camera.updateProjectionMatrix();
      renderer.setSize(w, h);
    });
    ro.observe(container);

    let rafId = 0;
    let active = true;
    const clock = new THREE.Clock();

    const animate = () => {
      if (!active) {
        rafId = 0;
        return;
      }
      rafId = window.requestAnimationFrame(animate);
      const t = clock.getElapsedTime();
      const s = stateRef.current;

      const isGreen = s.isBreak || s.status === 'COMPLETED';
      const dark = s.theme === 'dark';

      const primary = isGreen ? '#10b981' : dark ? '#3b82f6' : '#2563eb';
      const secondary = isGreen ? '#34d399' : '#6366f1';

      arcMat.color.set(primary);
      arcMat.emissive.set(primary);
      arcMat.emissiveIntensity = s.status === 'RUNNING' ? 0.55 + Math.sin(t * 2.2) * 0.18 : 0.3;
      coreMat.color.set(secondary);
      coreMat.emissive.set(primary);
      coreMat.emissiveIntensity = s.status === 'COMPLETED' ? 0.55 : s.status === 'RUNNING' ? 0.28 : 0.12;
      haloMat.color.set(secondary);
      dotMat.color.set(isGreen ? '#34d399' : '#06b6d4');
      dotMat.emissive.set(isGreen ? '#34d399' : '#06b6d4');
      trackMat.color.set(dark ? '#475569' : '#cbd5e1');
      trackMat.opacity = dark ? 0.32 : 0.45;
      scene.environmentIntensity = dark ? 0.72 : 0.9;

      // Update progress arc quantized to 1% to avoid recreating geometry every frame
      const pct = s.status === 'IDLE' ? 0.28 : Math.max(0.02, Math.min(1, s.progress));
      const quantized = Math.round(pct * 100);
      if (quantized !== currentArcKey) {
        currentArcKey = quantized;
        const oldGeo = arcMesh.geometry;
        arcMesh.geometry = new THREE.TorusGeometry(
          arcRadius,
          0.095,
          20,
          Math.max(12, Math.round(maxSeg * (quantized / 100))),
          Math.PI * 2 * (quantized / 100),
        );
        oldGeo.dispose();
      }

      const speed = s.status === 'PAUSED' ? 0.15 : s.status === 'COMPLETED' ? 0.9 : 0.45;
      const breath = s.status === 'RUNNING' ? 1 + Math.sin(t * 1.65) * 0.055 : 1;
      core.scale.setScalar(breath);
      core.rotation.y = t * speed * 0.6;
      core.rotation.x = t * speed * 0.3;

      halo.rotation.z = t * speed * 0.85;
      halo.rotation.y = Math.sin(t * 0.4) * 0.25;

      const dotAngle = t * speed * 1.2;
      dot.position.set(
        Math.cos(dotAngle) * 1.88,
        Math.sin(dotAngle) * 1.88 * Math.sin(Math.PI * 0.38),
        Math.sin(dotAngle) * 1.88 * Math.cos(Math.PI * 0.38),
      );

      root.rotation.y = Math.sin(t * 0.32) * 0.18;
      root.rotation.x = Math.cos(t * 0.24) * 0.12;

      renderer.render(scene, camera);
    };

    const stopObserve = observeActiveRendering(container, (isActive) => {
      active = isActive;
      if (active && rafId === 0) {
        clock.getDelta();
        animate();
      } else if (!active && rafId !== 0) {
        window.cancelAnimationFrame(rafId);
        rafId = 0;
      }
    });

    return () => {
      active = false;
      if (rafId !== 0) window.cancelAnimationFrame(rafId);
      stopObserve();
      ro.disconnect();
      disposeEnv();
      disposeSceneResources(scene, renderer);
    };
  }, []);

  return (
    <div
      ref={containerRef}
      className={`relative h-full w-full select-none ${className}`}
      aria-label="Vòng quỹ đạo tập trung Focus 3D"
      role="img"
    />
  );
}
