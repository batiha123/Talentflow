import axios from 'axios';
import { auth, isFirebaseConfigured } from '../firebase/config';

declare module 'axios' {
  interface AxiosRequestConfig {
    requireLiveResponse?: boolean;
  }
}

const TOKEN_STORAGE_KEY = 'talentflow_auth_token';

export const setStoredAuthToken = (token: string | null) => {
  if (token) {
    localStorage.setItem(TOKEN_STORAGE_KEY, token);
  } else {
    localStorage.removeItem(TOKEN_STORAGE_KEY);
  }
};

export const getStoredAuthToken = (): string | null => {
  return localStorage.getItem(TOKEN_STORAGE_KEY);
};

const getDefaultBaseUrl = (): string => {
  if (
    typeof window !== 'undefined' &&
    !window.location.hostname.includes('localhost') &&
    !window.location.hostname.includes('127.0.0.1')
  ) {
    const envUrl = (import.meta.env.VITE_API_BASE_URL || '').trim();
    return envUrl && !envUrl.includes('localhost') && envUrl.startsWith('http')
      ? envUrl.replace(/\/+$/, '')
      : 'https://talentflow-backend-5q32.onrender.com';
  }
  const envUrl = (import.meta.env.VITE_API_BASE_URL || '').trim();
  return envUrl ? envUrl.replace(/\/+$/, '') : 'https://talentflow-backend-5q32.onrender.com';
};

export const API_BASE_URL = getDefaultBaseUrl();

export const resolveFileUrl = (url?: string | null): string => {
  if (!url) return '';
  const trimmed = url.trim();
  if (!trimmed || trimmed === '#') return '';
  if (trimmed.startsWith('http://') || trimmed.startsWith('https://') || trimmed.startsWith('blob:') || trimmed.startsWith('data:')) {
    return trimmed;
  }
  if (trimmed.startsWith('/api/')) {
    return `${API_BASE_URL}${trimmed}`;
  }
  return trimmed;
};

export const api = axios.create({
  baseURL: API_BASE_URL,
  headers: {
    'Content-Type': 'application/json',
    'Bypass-Tunnel-Reminder': 'true',
  },
  timeout: 90000,
});

api.interceptors.request.use(async (config) => {
  config.headers['Bypass-Tunnel-Reminder'] = 'true';
  let token = getStoredAuthToken();

  if (isFirebaseConfigured && auth?.currentUser) {
    try {
      token = await auth.currentUser.getIdToken();
      setStoredAuthToken(token);
    } catch {
      // keep existing stored token
    }
  }

  if (token) {
    config.headers.Authorization = `Bearer ${token}`;
  }
  return config;
});

function isHtmlPage(data: any): boolean {
  if (typeof data !== 'string') return false;
  const trimmed = data.trim().toLowerCase();
  return (
    trimmed.startsWith('<!doctype html') ||
    trimmed.startsWith('<html') ||
    trimmed.includes('<div id="root">') ||
    trimmed.includes('<title>')
  );
}

api.interceptors.response.use(
  (response) => {
    if (isHtmlPage(response.data)) {
      return Promise.reject(new Error('Le serveur ne répond pas correctement. Veuillez réessayer.'));
    }
    return response;
  },
  (error) => {
    const status = error?.response?.status;
    const serverMessage = error?.response?.data?.message;

    if (error?.code === 'ECONNABORTED') {
      error.message = 'Le serveur démarre, veuillez patienter 30 secondes et réessayer.';
      return Promise.reject(error);
    }

    if (error?.code === 'ERR_NETWORK' || !error?.response) {
      error.message = 'Impossible de joindre le serveur. Vérifiez votre connexion et réessayer.';
      return Promise.reject(error);
    }

    let cleanMessage =
      typeof serverMessage === 'string' && serverMessage.trim()
        ? serverMessage
        : 'Une erreur est survenue. Veuillez réessayer.';

    if (!serverMessage) {
      if (!status || status >= 500) {
        cleanMessage = 'Le serveur est indisponible. Veuillez réessayer dans quelques instants.';
      } else if (status === 400) {
        cleanMessage = 'Informations invalides ou incomplètes.';
      } else if (status === 401) {
        cleanMessage = 'Identifiants incorrects ou session expirée.';
      } else if (status === 403) {
        cleanMessage = 'Accès refusé : votre profil ne permet pas cette action.';
      } else if (status === 404) {
        cleanMessage = 'Élément ou compte introuvable sur la plateforme.';
      } else if (status === 409) {
        cleanMessage = 'Cette opération a déjà été effectuée (doublon détecté).';
      } else if (status === 429) {
        cleanMessage = 'Trop de tentatives. Veuillez patienter avant de réessayer.';
      }
    }

    error.message = cleanMessage;
    return Promise.reject(error);
  }
);

export default api;
