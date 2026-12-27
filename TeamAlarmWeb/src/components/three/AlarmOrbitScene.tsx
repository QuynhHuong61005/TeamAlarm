import { useEffect, useRef } from 'react';
import * as THREE from 'three';
import {
  applyLocalRoomEnvironment,
  createSpatialRenderer,
  disposeSceneResources,
  observeActiveRendering,
} from './sceneUtils';

interface AlarmOrbitSceneProps {
  theme: 'light' | 'dark';
  urgent?: boolean;
  className?: string;
}

export default function AlarmOrbitScene({
  theme,
  urgent = false,
  className = '',
}: AlarmOrbitSceneProps) {
  const containerRef = useRef<HTMLDivElement>(null);
  const stateRef = useRef({ theme, urgent });
  stateRef.current = { theme, urgent };

  useEffect(() => {
    const container = containerRef.current;
    if (!container) return;

    const renderer = createSpatialRenderer(container);
    const scene = new THREE.Scene();
    const disposeEnv = applyLocalRoomEnvironment(renderer, scene, stateRef.current.theme);

    const camera = new THREE.PerspectiveCamera(
      36,
      Math.max(1, container.clientWidth) / Math.max(1, container.clientHeight),
      0.1,
      100,
    );
    camera.position.set(0, 0.25, 4.9);

    const hemi = new THREE.HemisphereLight('#ffffff', '#0f172a', 1.1);
    scene.add(hemi);
    const key = new THREE.DirectionalLight('#ffffff', 2.2);
    key.position.set(3, 4, 5);
    scene.add(key);
    const accent = new THREE.PointLight('#f59e0b', 4.5, 10, 1.5);
    accent.position.set(-2, 1, 3);
    scene.add(accent);

    // Sculpted 3D Bell pivoted from its top crown
    const bellPivot = new THREE.Group();
    bellPivot.position.y = 0.72;
    scene.add(bellPivot);

    const bellMat = new THREE.MeshPhysicalMaterial({
      color: new THREE.Color('#2563eb'),
      metalness: 0.72,
      roughness: 0.16,
      clearcoat: 1,
      clearcoatRoughness: 0.1,
      emissive: new THREE.Color('#2563eb'),
      emissiveIntensity: 0.28,
    });

    const bellPoints = [
      new THREE.Vector2(0.01, 0.0),
      new THREE.Vector2(0.24, -0.02),
      new THREE.Vector2(0.46, -0.2),
      new THREE.Vector2(0.56, -0.58),
      new THREE.Vector2(0.64, -0.92),
      new THREE.Vector2(0.84, -1.12),
      new THREE.Vector2(0.86, -1.2),
      new THREE.Vector2(0.76, -1.2),
    ];
    const bellBody = new THREE.Mesh(new THREE.LatheGeometry(bellPoints, 48), bellMat);
    bellPivot.add(bellBody);

    const ringAccentMat = new THREE.MeshStandardMaterial({
      color: new THREE.Color('#f59e0b'),
      metalness: 0.85,
      roughness: 0.18,
      emissive: new THREE.Color('#f59e0b'),
      emissiveIntensity: 0.4,
    });

    const crown = new THREE.Mesh(new THREE.TorusGeometry(0.16, 0.048, 16, 32), ringAccentMat);
    crown.position.y = 0.06;
    bellPivot.add(crown);

    const clapper = new THREE.Mesh(new THREE.SphereGeometry(0.18, 24, 24), ringAccentMat);
    clapper.position.y = -1.24;
    bellPivot.add(clapper);

    // 2 expanding shockwave orbital rings
    const wave1Mat = new THREE.MeshBasicMaterial({
      color: new THREE.Color('#3b82f6'),
      transparent: true,
      opacity: 0.65,
    });
    const wave2Mat = new THREE.MeshBasicMaterial({
      color: new THREE.Color('#f59e0b'),
      transparent: true,
      opacity: 0.5,
    });
    const wave1 = new THREE.Mesh(new THREE.TorusGeometry(1.0, 0.026, 12, 72), wave1Mat);
    const wave2 = new THREE.Mesh(new THREE.TorusGeometry(1.0, 0.02, 12, 72), wave2Mat);
    wave1.rotation.set(Math.PI * 0.42, 0.25, 0);
    wave2.rotation.set(Math.PI * 0.58, -0.32, 0);
    scene.add(wave1, wave2);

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
      const { urgent: isUrgent, theme: th } = stateRef.current;

      const primary = isUrgent ? '#f43f5e' : th === 'dark' ? '#3b82f6' : '#2563eb';
      const secondary = isUrgent ? '#fb7185' : '#f59e0b';

      bellMat.color.set(primary);
      bellMat.emissive.set(primary);
      bellMat.emissiveIntensity = isUrgent ? 0.52 : 0.25;
      ringAccentMat.color.set(secondary);
      ringAccentMat.emissive.set(secondary);
      accent.color.set(secondary);
      accent.intensity = isUrgent ? 5.5 : 3.6;
      wave1Mat.color.set(primary);
      wave2Mat.color.set(secondary);
      scene.environmentIntensity = th === 'dark' ? 0.72 : 0.92;

      // Rhythmic energetic bell swing
      const freq = isUrgent ? 14 : 9;
      const amp = isUrgent ? 0.28 : 0.18;
      bellPivot.rotation.z = Math.sin(t * freq) * amp;
      bellPivot.rotation.y = Math.sin(t * 1.4) * 0.26;
      clapper.position.x = -Math.sin(t * freq - 0.5) * 0.14;

      // Expanding shockwave rings
      const p1 = (t * (isUrgent ? 1.15 : 0.8)) % 1;
      const p2 = (t * (isUrgent ? 1.15 : 0.8) + 0.5) % 1;
      wave1.scale.setScalar(0.85 + p1 * 1.05);
      wave1Mat.opacity = (1 - p1) * 0.7;
      wave2.scale.setScalar(0.85 + p2 * 1.05);
      wave2Mat.opacity = (1 - p2) * 0.55;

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
      aria-label="Chuông báo thức 3D"
      role="img"
    />
  );
}
