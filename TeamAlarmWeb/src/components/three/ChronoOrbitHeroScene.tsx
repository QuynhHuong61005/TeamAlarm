import { useEffect, useRef } from 'react';
import * as THREE from 'three';
import {
  applyLocalRoomEnvironment,
  createSpatialRenderer,
  disposeSceneResources,
  observeActiveRendering,
} from './sceneUtils';

interface ChronoOrbitHeroSceneProps {
  theme: 'light' | 'dark';
  variant: 'hero' | 'auth';
  className?: string;
}

const ORBIT_NODES = [
  { color: '#10b981', radius: 2.38, tiltX: 0.36, tiltZ: -0.22, speed: 0.42, phase: 0.3, size: 0.145 },
  { color: '#6366f1', radius: 2.38, tiltX: 0.36, tiltZ: -0.22, speed: 0.42, phase: 3.45, size: 0.125 },
  { color: '#f59e0b', radius: 2.68, tiltX: -0.48, tiltZ: 0.28, speed: -0.28, phase: 1.4, size: 0.13 },
  { color: '#06b6d4', radius: 2.08, tiltX: 0.92, tiltZ: 0.16, speed: 0.56, phase: 2.2, size: 0.115 },
  { color: '#2563eb', radius: 2.68, tiltX: -0.48, tiltZ: 0.28, speed: -0.28, phase: 4.55, size: 0.11 },
];

export default function ChronoOrbitHeroScene({
  theme,
  variant,
  className = '',
}: ChronoOrbitHeroSceneProps) {
  const containerRef = useRef<HTMLDivElement>(null);
  const themeRef = useRef<'light' | 'dark'>(theme);
  const applyThemeFnRef = useRef<((t: 'light' | 'dark') => void) | null>(null);

  useEffect(() => {
    themeRef.current = theme;
    applyThemeFnRef.current?.(theme);
  }, [theme]);

  useEffect(() => {
    const container = containerRef.current;
    if (!container) return;

    const renderer = createSpatialRenderer(container);
    const scene = new THREE.Scene();
    const disposeEnv = applyLocalRoomEnvironment(renderer, scene, themeRef.current);

    const camera = new THREE.PerspectiveCamera(
      variant === 'hero' ? 38 : 42,
      Math.max(1, container.clientWidth) / Math.max(1, container.clientHeight),
      0.1,
      100,
    );
    camera.position.set(0, 0.25, variant === 'hero' ? 6.6 : 6.2);

    // Soft studio lighting
    const hemiLight = new THREE.HemisphereLight('#dbeafe', '#1e1b4b', 0.9);
    scene.add(hemiLight);

    const keyLight = new THREE.DirectionalLight('#60a5fa', 2.4);
    keyLight.position.set(4, 5, 6);
    scene.add(keyLight);

    const rimLight = new THREE.DirectionalLight('#818cf8', 1.8);
    rimLight.position.set(-5, -2, -3);
    scene.add(rimLight);

    const accentPoint = new THREE.PointLight('#06b6d4', 3.2, 12, 1.8);
    accentPoint.position.set(2.5, -1.8, 2.8);
    scene.add(accentPoint);

    // Root rig for drag rotation + parallax
    const rig = new THREE.Group();
    scene.add(rig);

    // 1. Outer metallic chrono bezel
    const bezelMat = new THREE.MeshPhysicalMaterial({
      color: new THREE.Color('#2563eb'),
      metalness: 0.78,
      roughness: 0.18,
      clearcoat: 1,
      clearcoatRoughness: 0.12,
    });
    const outerBezel = new THREE.Mesh(new THREE.TorusGeometry(1.52, 0.115, 36, 96), bezelMat);
    rig.add(outerBezel);

    // 2. Frosted glass inner lens
    const glassMat = new THREE.MeshPhysicalMaterial({
      color: new THREE.Color('#e0f2fe'),
      metalness: 0.05,
      roughness: 0.12,
      transmission: 0.72,
      thickness: 0.5,
      ior: 1.45,
      transparent: true,
      opacity: 0.52,
    });
    const dialPlate = new THREE.Mesh(new THREE.CylinderGeometry(1.42, 1.42, 0.1, 64), glassMat);
    dialPlate.rotation.x = Math.PI / 2;
    dialPlate.position.z = -0.04;
    rig.add(dialPlate);

    // 3. Inner brushed gyroscope ring
    const gyroMat = new THREE.MeshStandardMaterial({
      color: new THREE.Color('#6366f1'),
      metalness: 0.85,
      roughness: 0.22,
      emissive: new THREE.Color('#4f46e5'),
      emissiveIntensity: 0.2,
    });
    const innerGyro = new THREE.Mesh(new THREE.TorusGeometry(1.88, 0.032, 20, 96), gyroMat);
    innerGyro.rotation.x = Math.PI * 0.32;
    innerGyro.rotation.y = Math.PI * 0.16;
    rig.add(innerGyro);

    // 4. Thin precision dial inner ring
    const dialRingMat = new THREE.MeshStandardMaterial({
      color: new THREE.Color('#cbd5e1'),
      metalness: 0.65,
      roughness: 0.25,
    });
    const innerDialRing = new THREE.Mesh(new THREE.TorusGeometry(1.26, 0.015, 12, 64), dialRingMat);
    innerDialRing.position.z = 0.04;
    rig.add(innerDialRing);

    // 5. 12 Hour markers
    const tickMatMajor = new THREE.MeshStandardMaterial({
      color: new THREE.Color('#f8fafc'),
      metalness: 0.6,
      roughness: 0.25,
    });
    const tickMatMinor = new THREE.MeshStandardMaterial({
      color: new THREE.Color('#94a3b8'),
      metalness: 0.5,
      roughness: 0.35,
    });
    for (let i = 0; i < 12; i++) {
      const major = i % 3 === 0;
      const tick = new THREE.Mesh(
        new THREE.BoxGeometry(major ? 0.055 : 0.03, major ? 0.2 : 0.12, 0.045),
        major ? tickMatMajor : tickMatMinor,
      );
      const angle = (i / 12) * Math.PI * 2;
      const r = 1.07;
      tick.position.set(Math.sin(angle) * r, Math.cos(angle) * r, 0.06);
      tick.rotation.z = -angle;
      rig.add(tick);
    }

    // 6. Live clock hands (synced to real system time)
    const hourHandPivot = new THREE.Group();
    hourHandPivot.position.z = 0.11;
    const hourHandMat = new THREE.MeshStandardMaterial({
      color: new THREE.Color('#0f172a'),
      metalness: 0.72,
      roughness: 0.22,
    });
    const hourHand = new THREE.Mesh(new THREE.BoxGeometry(0.075, 0.64, 0.05), hourHandMat);
    hourHand.position.y = 0.26;
    hourHandPivot.add(hourHand);
    rig.add(hourHandPivot);

    const minHandPivot = new THREE.Group();
    minHandPivot.position.z = 0.16;
    const minHandMat = new THREE.MeshStandardMaterial({
      color: new THREE.Color('#2563eb'),
      metalness: 0.65,
      roughness: 0.18,
      emissive: new THREE.Color('#2563eb'),
      emissiveIntensity: 0.25,
    });
    const minHand = new THREE.Mesh(new THREE.BoxGeometry(0.05, 0.94, 0.04), minHandMat);
    minHand.position.y = 0.4;
    minHandPivot.add(minHand);
    rig.add(minHandPivot);

    const secHandPivot = new THREE.Group();
    secHandPivot.position.z = 0.2;
    const secHandMat = new THREE.MeshStandardMaterial({
      color: new THREE.Color('#f59e0b'),
      metalness: 0.4,
      roughness: 0.2,
      emissive: new THREE.Color('#f59e0b'),
      emissiveIntensity: 0.55,
    });
    const secHand = new THREE.Mesh(new THREE.BoxGeometry(0.022, 1.18, 0.022), secHandMat);
    secHand.position.y = 0.42;
    secHandPivot.add(secHand);
    rig.add(secHandPivot);

    // Center cap
    const cap = new THREE.Mesh(
      new THREE.CylinderGeometry(0.11, 0.13, 0.18, 32),
      bezelMat,
    );
    cap.rotation.x = Math.PI / 2;
    cap.position.z = 0.14;
    rig.add(cap);

    // 7. Orbital tracks & luminous team/event spheres
    const orbitTrackMats: THREE.MeshBasicMaterial[] = [];
    const uniqueTracks = new Map<string, { radius: number; tiltX: number; tiltZ: number }>();
    for (const node of ORBIT_NODES) {
      uniqueTracks.set(`${node.radius}:${node.tiltX}:${node.tiltZ}`, {
        radius: node.radius,
        tiltX: node.tiltX,
        tiltZ: node.tiltZ,
      });
    }
    for (const track of uniqueTracks.values()) {
      const mat = new THREE.MeshBasicMaterial({
        color: new THREE.Color('#64748b'),
        transparent: true,
        opacity: 0.28,
      });
      orbitTrackMats.push(mat);
      const trackRing = new THREE.Mesh(new THREE.TorusGeometry(track.radius, 0.0085, 8, 96), mat);
      trackRing.rotation.set(Math.PI / 2 + track.tiltX, 0, track.tiltZ);
      rig.add(trackRing);
    }

    const orbitingMeshes = ORBIT_NODES.map((cfg) => {
      const group = new THREE.Group();
      group.rotation.set(cfg.tiltX, 0, cfg.tiltZ);
      const sphereMat = new THREE.MeshPhysicalMaterial({
        color: new THREE.Color(cfg.color),
        metalness: 0.22,
        roughness: 0.14,
        clearcoat: 1,
        emissive: new THREE.Color(cfg.color),
        emissiveIntensity: 0.45,
      });
      const sphere = new THREE.Mesh(new THREE.SphereGeometry(cfg.size, 28, 28), sphereMat);
      group.add(sphere);
      rig.add(group);
      return { cfg, sphere, mat: sphereMat };
    });

    // Subtle floating star/dust halo
    const particleCount = variant === 'hero' ? 48 : 30;
    const positions = new Float32Array(particleCount * 3);
    for (let i = 0; i < particleCount; i++) {
      const r = 2.6 + (i % 5) * 0.34;
      const theta = (i / particleCount) * Math.PI * 2;
      const phi = ((i * 73) % 100) / 100 * Math.PI - Math.PI / 2;
      positions[i * 3] = Math.cos(theta) * Math.cos(phi) * r;
      positions[i * 3 + 1] = Math.sin(phi) * r * 0.78;
      positions[i * 3 + 2] = Math.sin(theta) * Math.cos(phi) * r * 0.65;
    }
    const pGeo = new THREE.BufferGeometry();
    pGeo.setAttribute('position', new THREE.BufferAttribute(positions, 3));
    const pMat = new THREE.PointsMaterial({
      size: 0.045,
      color: new THREE.Color('#60a5fa'),
      transparent: true,
      opacity: 0.6,
    });
    const particles = new THREE.Points(pGeo, pMat);
    rig.add(particles);

    // Theme updater without tearing down WebGL context
    const applyTheme = (t: 'light' | 'dark') => {
      const dark = t === 'dark';
      scene.environmentIntensity = dark ? 0.72 : 0.94;
      hemiLight.color.set(dark ? '#93c5fd' : '#eff6ff');
      hemiLight.groundColor.set(dark ? '#0f172a' : '#cbd5e1');
      hemiLight.intensity = dark ? 0.85 : 1.15;
      keyLight.intensity = dark ? 2.5 : 2.1;
      rimLight.color.set(dark ? '#818cf8' : '#6366f1');
      accentPoint.intensity = dark ? 3.8 : 2.2;

      bezelMat.color.set(dark ? '#3b82f6' : '#2563eb');
      glassMat.color.set(dark ? '#1e3a8a' : '#f8fafc');
      glassMat.opacity = dark ? 0.36 : 0.54;
      gyroMat.color.set(dark ? '#818cf8' : '#4f46e5');
      gyroMat.emissiveIntensity = dark ? 0.42 : 0.14;
      dialRingMat.color.set(dark ? '#64748b' : '#cbd5e1');
      tickMatMajor.color.set(dark ? '#f8fafc' : '#0f172a');
      tickMatMinor.color.set(dark ? '#94a3b8' : '#64748b');
      hourHandMat.color.set(dark ? '#f8fafc' : '#0f172a');
      minHandMat.color.set(dark ? '#60a5fa' : '#2563eb');
      pMat.color.set(dark ? '#818cf8' : '#3b82f6');
      pMat.opacity = dark ? 0.65 : 0.45;
      for (const m of orbitTrackMats) {
        m.color.set(dark ? '#94a3b8' : '#475569');
        m.opacity = dark ? 0.32 : 0.24;
      }
    };
    applyTheme(themeRef.current);
    applyThemeFnRef.current = applyTheme;

    // Interactive pointer drag & parallax
    let isDragging = false;
    let lastX = 0;
    let lastY = 0;
    let rotY = -0.22;
    let rotX = 0.14;
    let velY = 0;
    let velX = 0;
    let pointerX = 0;
    let pointerY = 0;

    const canvas = renderer.domElement;
    canvas.style.touchAction = 'pan-y';
    canvas.style.cursor = variant === 'hero' ? 'grab' : 'default';

    const onPointerDown = (e: PointerEvent) => {
      if (variant !== 'hero') return;
      isDragging = true;
      lastX = e.clientX;
      lastY = e.clientY;
      canvas.style.cursor = 'grabbing';
      canvas.setPointerCapture?.(e.pointerId);
    };
    const onPointerMove = (e: PointerEvent) => {
      const rect = container.getBoundingClientRect();
      if (rect.width > 0 && rect.height > 0) {
        pointerX = ((e.clientX - rect.left) / rect.width - 0.5) * 2;
        pointerY = ((e.clientY - rect.top) / rect.height - 0.5) * 2;
      }
      if (!isDragging) return;
      const dx = e.clientX - lastX;
      const dy = e.clientY - lastY;
      lastX = e.clientX;
      lastY = e.clientY;
      velY = dx * 0.0065;
      velX = dy * 0.0055;
      rotY += velY;
      rotX = Math.max(-0.9, Math.min(0.9, rotX + velX));
    };
    const onPointerUp = (e: PointerEvent) => {
      if (!isDragging) return;
      isDragging = false;
      canvas.style.cursor = 'grab';
      canvas.releasePointerCapture?.(e.pointerId);
    };

    canvas.addEventListener('pointerdown', onPointerDown);
    window.addEventListener('pointermove', onPointerMove);
    window.addEventListener('pointerup', onPointerUp);

    // ResizeObserver
    const ro = new ResizeObserver(() => {
      const w = Math.max(1, container.clientWidth);
      const h = Math.max(1, container.clientHeight);
      camera.aspect = w / h;
      camera.updateProjectionMatrix();
      renderer.setSize(w, h);
    });
    ro.observe(container);

    // Animation loop paused when offscreen or tab hidden
    let rafId = 0;
    let active = true;
    const clock = new THREE.Clock();

    const animate = () => {
      if (!active) {
        rafId = 0;
        return;
      }
      rafId = window.requestAnimationFrame(animate);
      const elapsed = clock.getElapsedTime();

      // Sync real clock hands
      const now = new Date();
      const s = now.getSeconds() + now.getMilliseconds() / 1000;
      const m = now.getMinutes() + s / 60;
      const h = (now.getHours() % 12) + m / 60;
      secHandPivot.rotation.z = -(s / 60) * Math.PI * 2;
      minHandPivot.rotation.z = -(m / 60) * Math.PI * 2;
      hourHandPivot.rotation.z = -(h / 12) * Math.PI * 2;

      // Orbit nodes
      for (const item of orbitingMeshes) {
        const a = elapsed * item.cfg.speed + item.cfg.phase;
        item.sphere.position.set(
          Math.cos(a) * item.cfg.radius,
          0,
          Math.sin(a) * item.cfg.radius,
        );
      }

      // Inner gyro counter-rotation + breathing float
      innerGyro.rotation.z = elapsed * 0.24;
      particles.rotation.y = elapsed * 0.04;
      rig.position.y = Math.sin(elapsed * 0.85) * 0.08;

      if (!isDragging) {
        rotY += velY;
        rotX = Math.max(-0.9, Math.min(0.9, rotX + velX));
        velY *= 0.94;
        velX *= 0.94;
        if (variant === 'auth') {
          rotY = Math.sin(elapsed * 0.25) * 0.34;
          rotX = 0.16 + Math.cos(elapsed * 0.2) * 0.06;
        }
      }

      const targetY = rotY + pointerX * (variant === 'hero' ? 0.16 : 0.09);
      const targetX = rotX + pointerY * (variant === 'hero' ? 0.11 : 0.07);
      rig.rotation.y += (targetY - rig.rotation.y) * 0.08;
      rig.rotation.x += (targetX - rig.rotation.x) * 0.08;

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
      canvas.removeEventListener('pointerdown', onPointerDown);
      window.removeEventListener('pointermove', onPointerMove);
      window.removeEventListener('pointerup', onPointerUp);
      applyThemeFnRef.current = null;
      disposeEnv();
      disposeSceneResources(scene, renderer);
    };
  }, [variant]);

  return (
    <div
      ref={containerRef}
      className={`relative h-full w-full select-none ${className}`}
      aria-label="Mô hình đồng hồ quỹ đạo Chrono Orbit 3D"
      role="img"
    />
  );
}
