import axios from 'axios';
import { auth, isFirebaseConfigured } from '../firebase/config';
import { REAL_MYSQL_SEED } from './standaloneData';

declare module 'axios' {
  interface AxiosRequestConfig {
    requireLiveResponse?: boolean;
  }
}

const TOKEN_STORAGE_KEY = 'talentflow_auth_token';
const PROFILE_STORAGE_KEY = 'talentflow_candidat_profile';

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
  if (typeof window !== 'undefined' && !window.location.hostname.includes('localhost') && !window.location.hostname.includes('127.0.0.1')) {
    return import.meta.env.VITE_API_BASE_URL && !import.meta.env.VITE_API_BASE_URL.includes('localhost')
      ? import.meta.env.VITE_API_BASE_URL
      : 'https://talentflow-backend-5q32.onrender.com';
  }
  return import.meta.env.VITE_API_BASE_URL || 'https://talentflow-backend-5q32.onrender.com';
};

export const api = axios.create({
  baseURL: getDefaultBaseUrl(),
  headers: {
    'Content-Type': 'application/json',
    'Bypass-Tunnel-Reminder': 'true',
  },
  timeout: 90000, // 90s — Render free tier can take up to 90s to wake from sleep
});

api.interceptors.request.use(async (config) => {
  config.headers['Bypass-Tunnel-Reminder'] = 'true';
  let token = getStoredAuthToken();

  if (isFirebaseConfigured && auth?.currentUser) {
    try {
      token = await auth.currentUser.getIdToken();
      setStoredAuthToken(token);
    } catch {
      // keep fallback token if any
    }
  }

  if (token) {
    config.headers.Authorization = `Bearer ${token}`;
  }
  return config;
});

// Helper to detect if an answer is the static SPA HTML page from Surge/Vercel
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

const OFFLINE_USERS_KEY = 'talentflow_offline_users';

function getOfflineUsers(): any[] {
  try {
    const stored = localStorage.getItem(OFFLINE_USERS_KEY);
    return stored ? JSON.parse(stored) : [];
  } catch { return []; }
}

function saveOfflineUser(user: any) {
  const users = getOfflineUsers();
  const idx = users.findIndex((u: any) => u.email === user.email);
  if (idx >= 0) users[idx] = user;
  else users.push(user);
  localStorage.setItem(OFFLINE_USERS_KEY, JSON.stringify(users));
}

// In-memory + LocalStorage fallback provider for 100% offline & static cloud host operation
function getAutonomousResponse(url: string, method: string = 'get', bodyData?: any, queryParams?: any) {
  const normUrl = url.toLowerCase();
  const normMethod = method.toLowerCase();

  // 0. Offres for Admin & Company Dashboards (Direct Array)
  if (normUrl.includes('/api/admin/offres') || normUrl.includes('/api/offres/me')) {
    return { data: REAL_MYSQL_SEED.offres };
  }

  // -1. User sync / registration (offline fallback — creates user in localStorage)
  if (normUrl.includes('/api/users/sync') && (normMethod === 'post' || normMethod === 'put')) {
    try {
      const payload = typeof bodyData === 'string' ? JSON.parse(bodyData) : (bodyData || {});
      const newId = Date.now() % 1000000;
      const role = payload.role || 'CANDIDAT';
      const newUser: any = {
        id: newId,
        firebaseUid: payload.firebaseUid || `uid-${newId}`,
        nom: payload.nom || 'Utilisateur',
        email: payload.email || '',
        telephone: payload.telephone || '',
        role,
        dateCreation: new Date().toISOString().split('T')[0],
        actif: true,
      };
      let candidat = null;
      let entreprise = null;
      if (role === 'CANDIDAT') {
        candidat = {
          id: newId,
          titreProfil: payload.titreProfil || 'Professionnel',
          adresse: '',
          competences: '',
          cvUrl: null,
          photoUrl: payload.photoUrl || null,
          actif: true,
        };
      } else if (role === 'ENTREPRISE') {
        entreprise = {
          id: newId,
          nomEntreprise: payload.nomEntreprise || payload.nom || 'Mon Entreprise',
          secteur: payload.secteur || 'Technologie',
          adresse: '',
          logoUrl: payload.logoUrl || null,
          actif: true,
        };
      }
      const record = { user: newUser, candidat, entreprise };
      // Persist user record for /api/users/me lookup
      localStorage.setItem('talentflow_current_user', JSON.stringify(record));
      if (candidat) localStorage.setItem(PROFILE_STORAGE_KEY, JSON.stringify(candidat));
      return { data: record };
    } catch {
      return { data: { user: { id: 1, nom: 'Utilisateur', email: '', role: 'CANDIDAT', dateCreation: new Date().toISOString().split('T')[0], actif: true }, candidat: null, entreprise: null } };
    }
  }

  // 0.1 Users list for Admin Dashboard
  if (normUrl.includes('/api/admin/users')) {
    const allUsers = [
      { id: 99, nom: 'Alexandre Moreau', email: 'admin@talentflow.io', telephone: '+33 1 40 50 60 70', role: 'ADMIN', dateCreation: '2026-01-01', actif: true },
      { id: 5, nom: 'Sophie Mercier (Nova Studio)', email: 'recrutement@novastudio.io', telephone: '+33 1 88 22 44 10', role: 'ENTREPRISE', dateCreation: '2026-01-10', actif: true },
      { id: 1, nom: 'Marie Dubois', email: 'marie.dubois@talentflow.io', telephone: '+33 6 45 88 21 90', role: 'CANDIDAT', dateCreation: '2026-01-10', actif: true },
      { id: 6, nom: 'Thomas Laurent (FinPulse)', email: 'rh@finpulse.fr', telephone: '+33 1 55 66 77 88', role: 'ENTREPRISE', dateCreation: '2026-01-15', actif: true },
      { id: 2, nom: 'Lucas Martin', email: 'lucas.martin@talentflow.io', telephone: '+33 6 12 34 56 78', role: 'CANDIDAT', dateCreation: '2026-02-01', actif: true },
      { id: 3, nom: 'Camille Bernard', email: 'camille.bernard@talentflow.io', telephone: '+33 6 98 76 54 32', role: 'CANDIDAT', dateCreation: '2026-02-05', actif: true },
      { id: 7, nom: 'Élodie Roux (CloudScale)', email: 'recrutement@cloudscale.io', telephone: '+33 4 78 90 12 34', role: 'ENTREPRISE', dateCreation: '2026-02-10', actif: true },
      { id: 26, nom: 'Ritej (rtat)', email: 'ritej@gmail.com', telephone: '+33 6 55 32 69 63', role: 'ENTREPRISE', dateCreation: '2026-02-15', actif: true },
    ];
    return {
      data: {
        content: allUsers,
        totalElements: allUsers.length,
        totalPages: 1,
        size: 50,
        number: 0,
      },
    };
  }

  // 1. Offres list & detail
  if (normUrl.includes('/api/offres')) {
    const idMatch = normUrl.match(/\/api\/offres\/(\d+)/);
    if (idMatch) {
      const id = Number(idMatch[1]);
      const found = REAL_MYSQL_SEED.offres.find((o) => o.id === id) || REAL_MYSQL_SEED.offres[0];
      return { data: found };
    }
    let filtered = [...REAL_MYSQL_SEED.offres];
    try {
      let searchParams = new URLSearchParams();
      const qIndex = url.indexOf('?');
      if (qIndex !== -1) {
        searchParams = new URLSearchParams(url.substring(qIndex));
      }
      const kw = (queryParams?.keyword || searchParams.get('keyword'))?.toLowerCase();
      const loc = (queryParams?.localisation || searchParams.get('localisation'))?.toLowerCase();
      const tc = queryParams?.typeContrat || searchParams.get('typeContrat');
      const cat = queryParams?.categorie || searchParams.get('categorie');
      if (kw) {
        filtered = filtered.filter((o) =>
          o.titre.toLowerCase().includes(kw) ||
          o.nomEntreprise.toLowerCase().includes(kw) ||
          (o.competencesRequises || '').toLowerCase().includes(kw)
        );
      }
      if (loc) filtered = filtered.filter((o) => (o.localisation || '').toLowerCase().includes(loc));
      if (tc) filtered = filtered.filter((o) => o.typeContrat === tc);
      if (cat) filtered = filtered.filter((o) => (o.categorie || '').toLowerCase() === cat.toLowerCase());
    } catch {}
    return {
      data: {
        content: filtered,
        totalElements: filtered.length,
        totalPages: Math.max(1, Math.ceil(filtered.length / 20)),
        size: 20,
        number: 0,
      },
    };
  }

  // 2. Entreprises list & detail (Annuaire)
  if (normUrl.includes('/api/entreprises')) {
    const idMatch = normUrl.match(/\/api\/entreprises\/(\d+)/);
    if (idMatch) {
      const id = Number(idMatch[1]);
      const found = REAL_MYSQL_SEED.entreprises.find((e) => e.id === id) || REAL_MYSQL_SEED.entreprises[0];
      return { data: found };
    }
    return { data: REAL_MYSQL_SEED.entreprises };
  }

  // 3. Stats
  if (normUrl.includes('/api/stats/public')) {
    return { data: REAL_MYSQL_SEED.stats };
  }
  if (normUrl.includes('/api/stats/entreprise')) {
    return {
      data: {
        totalOffres: 16,
        totalEntreprises: 10,
        totalCandidats: 12,
        totalCandidatures: (REAL_MYSQL_SEED.candidaturesDemo as any[]).length,
        totalEntretiens: (REAL_MYSQL_SEED.entretiensDemo as any[]).length,
        offerPerformance: [
          { name: "Full Stack Eng.", candidatures: 2 },
          { name: "Lead Designer", candidatures: 1 },
          { name: "Cloud Architect", candidatures: 3 },
          { name: "DevOps Eng.", candidatures: 1 },
        ],
      },
    };
  }

  if (normUrl.includes('/api/stats/admin')) {
    return {
      data: {
        totalOffres: 16,
        totalEntreprises: 10,
        totalCandidats: 12,
        totalCandidatures: 36,
        totalEntretiens: 8,
      },
    };
  }

  // 4. Candidate & User Profile Info
  if (normUrl.includes('/api/users/me')) {
    const token = getStoredAuthToken() || '';
    const currentPath = typeof window !== 'undefined' ? window.location.pathname.toLowerCase() : '';

    // Check if a custom-registered user is stored (from offline /api/users/sync)
    try {
      const currentUserRaw = localStorage.getItem('talentflow_current_user');
      if (currentUserRaw) {
        const currentUserRecord = JSON.parse(currentUserRaw);
        const cu = currentUserRecord.user;
        // Only use this record if the token matches this user's email
        if (cu && token && token.includes(cu.email)) {
          if (normMethod === 'put' || normMethod === 'patch') {
            try {
              const parsed = typeof bodyData === 'string' ? JSON.parse(bodyData) : bodyData;
              const updatedUser = { ...cu, ...parsed };
              currentUserRecord.user = updatedUser;
              localStorage.setItem('talentflow_current_user', JSON.stringify(currentUserRecord));
            } catch {}
          }
          return { data: currentUserRecord };
        }
      }
    } catch {}

    if (token.includes('entreprise') || currentPath.includes('entreprise')) {
      return {
        data: {
          user: {
            id: 5,
            firebaseUid: 'uid-entreprise-1',
            nom: 'Sophie Mercier (Nova Studio)',
            email: 'recrutement@novastudio.io',
            telephone: '+33 1 88 22 44 10',
            role: 'ENTREPRISE',
            dateCreation: '2026-01-10',
            actif: true,
          },
          candidat: null,
          entreprise: REAL_MYSQL_SEED.entreprises[0],
        },
      };
    }

    if (token.includes('admin') || currentPath.includes('admin')) {
      return {
        data: {
          user: {
            id: 99,
            firebaseUid: 'uid-admin-1',
            nom: 'Alexandre Moreau (Admin)',
            email: 'admin@talentflow.io',
            telephone: '+33 1 40 50 60 70',
            role: 'ADMIN',
            dateCreation: '2026-01-01',
            actif: true,
          },
          candidat: null,
          entreprise: null,
        },
      };
    }

    let savedCandidat = REAL_MYSQL_SEED.candidatDemo;
    try {
      const stored = localStorage.getItem(PROFILE_STORAGE_KEY);
      if (stored) savedCandidat = JSON.parse(stored);
    } catch {}

    if (normMethod === 'put' || normMethod === 'patch') {
      try {
        const parsed = typeof bodyData === 'string' ? JSON.parse(bodyData) : bodyData;
        const updated = { ...savedCandidat, ...parsed };
        localStorage.setItem(PROFILE_STORAGE_KEY, JSON.stringify(updated));
        return { data: { user: { ...REAL_MYSQL_SEED.userDemo, ...parsed }, candidat: updated, entreprise: null } };
      } catch {}
    }

    return {
      data: {
        user: REAL_MYSQL_SEED.userDemo,
        candidat: savedCandidat,
        entreprise: null,
      },
    };
  }

  if (normUrl.includes('/api/candidats/me')) {
    let savedCandidat = REAL_MYSQL_SEED.candidatDemo;
    try {
      const stored = localStorage.getItem(PROFILE_STORAGE_KEY);
      if (stored) savedCandidat = JSON.parse(stored);
    } catch {}

    if (normMethod === 'put' || normMethod === 'patch') {
      try {
        const parsed = typeof bodyData === 'string' ? JSON.parse(bodyData) : bodyData;
        const updated = { ...savedCandidat, ...parsed };
        localStorage.setItem(PROFILE_STORAGE_KEY, JSON.stringify(updated));
        return { data: updated };
      } catch {}
    }
    return { data: savedCandidat };
  }

  // 5. Applications (Candidatures)
  if (normUrl.includes('/api/candidatures/me') || normUrl.includes('/api/candidatures/entreprise')) {
    // Only demo accounts get seed data — real registered users start with empty list
    const token = getStoredAuthToken() || '';
    const isDemoAccount =
      token.includes('marie.dubois') ||
      token.includes('uid-candidat-1') ||
      token.includes('recrutement@novastudio') ||
      token.includes('uid-entreprise-1');
    return { data: isDemoAccount ? REAL_MYSQL_SEED.candidaturesDemo : [] };
  }

  // 6. Interviews (Entretiens)
  if (normUrl.includes('/api/entretiens/me')) {
    const token = getStoredAuthToken() || '';
    const isDemoAccount =
      token.includes('marie.dubois') ||
      token.includes('uid-candidat-1') ||
      token.includes('recrutement@novastudio') ||
      token.includes('uid-entreprise-1');
    return { data: isDemoAccount ? REAL_MYSQL_SEED.entretiensDemo : [] };
  }

  // 7. Wishlist / Favorites & Searches
  if (normUrl.includes('/api/favoris')) {
    const token = getStoredAuthToken() || '';
    const isDemoAccount =
      token.includes('marie.dubois') ||
      token.includes('uid-candidat-1');
    return {
      data: isDemoAccount
        ? [
            { id: 1, candidatId: 1, dateAjout: '2026-11-10', offre: REAL_MYSQL_SEED.offres[0] },
            { id: 2, candidatId: 1, dateAjout: '2026-11-12', offre: REAL_MYSQL_SEED.offres[1] },
          ]
        : [],
    };
  }

  if (normUrl.includes('/api/recherches')) {
    return { data: [] };
  }

  // 8. Technical evaluations & AI QCM
  if (normUrl.includes('/api/evaluations-tests')) {
    if (normUrl.includes('/passer')) {
      return {
        data: {
          note: 95,
          score: 95,
          bonnesReponses: 3,
          totalQuestions: 3,
          avisIA: 'Excellente maîtrise démontrée sur Java 21, Spring Boot 3 et React 19.',
          reussi: true,
        },
      };
    }
    if (normUrl.includes('/mes-passages') || normUrl.includes('/passages-entreprise')) {
      return { data: (REAL_MYSQL_SEED as any).passagesTestsDemo || [] };
    }
    if (normUrl.includes('/agent-chat')) {
      return {
        data: {
          reply: "J'ai configuré un test technique complet avec 3 questions QCM ciblées sur Java 21 et React 19.",
          questions: (REAL_MYSQL_SEED as any).testsTechniquesDemo?.[0]?.questions || [],
        },
      };
    }
    if (normUrl.includes('/entreprise') && !normUrl.includes('/tests')) {
      return { data: (REAL_MYSQL_SEED as any).evaluationsIADemo || [] };
    }
    return { data: (REAL_MYSQL_SEED as any).testsTechniquesDemo || [] };
  }

  // 9. Database viewer explorer
  if (normUrl.includes('/api/bd')) {
    return {
      data: {
        utilisateurs: [REAL_MYSQL_SEED.userDemo],
        offres: REAL_MYSQL_SEED.offres,
        entreprises: REAL_MYSQL_SEED.entreprises,
        candidatures: REAL_MYSQL_SEED.candidaturesDemo,
        entretiens: REAL_MYSQL_SEED.entretiensDemo,
      },
    };
  }

  // Default success for any POST/PUT/DELETE
  return { data: { success: true, message: 'Action enregistrée avec succès.' } };
}

// Interceptor: Catch both static Surge HTML rewrites and network errors
api.interceptors.response.use(
  (response) => {
    // If Surge returned 200 with index.html / 200.html instead of real JSON:
    if (isHtmlPage(response.data)) {
      if (response.config.requireLiveResponse) {
        throw new Error('Le serveur a renvoyé une réponse inattendue. Veuillez réessayer.');
      }
      const url = response.config?.url || '';
      const method = response.config?.method || 'get';
      return Promise.resolve(getAutonomousResponse(url, method, response.config?.data, response.config?.params));
    }
    return response;
  },
  (error) => {
    const url = error?.config?.url || '';
    const method = error?.config?.method || 'get';

    // Render free-tier cold start: ECONNABORTED means timeout waiting for server to wake
    if (error?.code === 'ECONNABORTED') {
      if (!error?.config?.requireLiveResponse) {
        return Promise.resolve(getAutonomousResponse(url, method, error?.config?.data, error?.config?.params));
      }
      error.message = 'Le serveur se reveille (Render gratuit). Patientez 30 secondes puis reessayez.';
      return Promise.reject(error);
    }

    // Offline / backend closed fallback:
    if (
      !error?.config?.requireLiveResponse && (
        error?.code === 'ERR_NETWORK' ||
        !error?.response ||
        error?.response?.status === 404 ||
        error?.response?.status >= 500
      )
    ) {
      return Promise.resolve(getAutonomousResponse(url, method, error?.config?.data, error?.config?.params));
    }

    const status = error?.response?.status;
    const serverMessage = error?.response?.data?.message;

    let cleanMessage =
      typeof serverMessage === 'string' && serverMessage.trim()
        ? serverMessage
        : 'Votre demande n’a pas pu aboutir. Veuillez vérifier vos informations et réessayer.';

    if (!serverMessage) {
      if (!status || status >= 500) {
        cleanMessage = 'Le serveur est indisponible. Veuillez réessayer dans quelques instants.';
      } else if (status === 400) {
        cleanMessage = 'Certaines informations saisies sont invalides ou incomplètes.';
      } else if (status === 401) {
        cleanMessage = 'Veuillez vous connecter à votre compte pour effectuer cette action.';
      } else if (status === 403) {
        cleanMessage = 'Accès réservé : votre profil actuel ne permet pas d’effectuer cette action.';
      } else if (status === 404) {
        cleanMessage = 'L’élément ou le compte recherché est introuvable sur la plateforme.';
      } else if (status === 409) {
        cleanMessage = 'Cette opération a déjà été effectuée (doublon détecté).';
      }
    }

    error.message = cleanMessage;
    return Promise.reject(error);
  }
);

export default api;
