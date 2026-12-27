import * as THREE from 'three';
import { RoomEnvironment } from 'three/examples/jsm/environments/RoomEnvironment.js';

export function createSpatialRenderer(container: HTMLElement): THREE.WebGLRenderer {
  const renderer = new THREE.WebGLRenderer({
    antialias: true,
    alpha: true,
    powerPreference: 'high-performance',
  });
  renderer.setPixelRatio(Math.min(window.devicePixelRatio || 1, 2));
  renderer.setSize(
    Math.max(1, container.clientWidth),
    Math.max(1, container.clientHeight),
  );
  renderer.toneMapping = THREE.ACESFilmicToneMapping;
  renderer.toneMappingExposure = 1.1;
  renderer.outputColorSpace = THREE.SRGBColorSpace;
  renderer.domElement.style.display = 'block';
  renderer.domElement.style.width = '100%';
  renderer.domElement.style.height = '100%';
  container.appendChild(renderer.domElement);
  return renderer;
}

export function applyLocalRoomEnvironment(
  renderer: THREE.WebGLRenderer,
  scene: THREE.Scene,
  theme: 'light' | 'dark',
): () => void {
  const pmrem = new THREE.PMREMGenerator(renderer);
  pmrem.compileEquirectangularShader();
  const roomEnv = new RoomEnvironment();
  const envTarget = pmrem.fromScene(roomEnv, 0.04);
  scene.environment = envTarget.texture;
  scene.environmentIntensity = theme === 'dark' ? 0.72 : 0.92;

  return () => {
    scene.environment = null;
    envTarget.dispose();
    roomEnv.dispose();
    pmrem.dispose();
  };
}

export function disposeSceneResources(
  scene: THREE.Scene,
  renderer: THREE.WebGLRenderer,
): void {
  scene.traverse((obj) => {
    const mesh = obj as THREE.Mesh & THREE.Line & THREE.Points;
    if (mesh.geometry && typeof mesh.geometry.dispose === 'function') {
      mesh.geometry.dispose();
    }
    const mat = mesh.material;
    if (Array.isArray(mat)) {
      for (const m of mat) disposeMaterial(m);
    } else if (mat) {
      disposeMaterial(mat);
    }
  });
  renderer.dispose();
  if (renderer.domElement.parentNode) {
    renderer.domElement.parentNode.removeChild(renderer.domElement);
  }
}

function disposeMaterial(material: THREE.Material): void {
  const rec = material as unknown as Record<string, unknown>;
  for (const val of Object.values(rec)) {
    if (val && val instanceof THREE.Texture) {
      val.dispose();
    }
  }
  material.dispose();
}

export function observeActiveRendering(
  el: HTMLElement,
  onActiveChange: (active: boolean) => void,
): () => void {
  let visible = true;
  let docVisible = typeof document === 'undefined' ? true : !document.hidden;

  const emit = () => onActiveChange(visible && docVisible);

  let io: IntersectionObserver | null = null;
  if (typeof IntersectionObserver !== 'undefined') {
    io = new IntersectionObserver(
      (entries) => {
        visible = entries.some((entry) => entry.isIntersecting);
        emit();
      },
      { threshold: 0.02 },
    );
    io.observe(el);
  }

  const onVis = () => {
    docVisible = !document.hidden;
    emit();
  };
  document.addEventListener('visibilitychange', onVis);

  emit();

  return () => {
    io?.disconnect();
    document.removeEventListener('visibilitychange', onVis);
  };
}
