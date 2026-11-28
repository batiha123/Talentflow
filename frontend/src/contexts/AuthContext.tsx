import React, { createContext, useContext, useEffect, useState } from 'react';
import {
  signInWithEmailAndPassword,
  createUserWithEmailAndPassword,
  signOut as firebaseSignOut,
  sendPasswordResetEmail,
  onAuthStateChanged,
} from 'firebase/auth';
import { auth, isFirebaseConfigured } from '../firebase/config';
import api, { setStoredAuthToken, getStoredAuthToken } from '../services/api';
import { Candidat, Entreprise, RoleUtilisateur, Utilisateur } from '../types';

interface RegisterPayload {
  nom: string;
  email: string;
  password: string;
  telephone?: string;
  role: 'CANDIDAT' | 'ENTREPRISE';
  nomEntreprise?: string;
  secteur?: string;
  titreProfil?: string;
  logoUrl?: string;
  photoUrl?: string;
}

interface AuthContextValue {
  user: Utilisateur | null;
  candidat: Candidat | null;
  entreprise: Entreprise | null;
  loading: boolean;
  isFirebaseActive: boolean;
  loginWithEmail: (email: string, password: string) => Promise<Utilisateur>;
  registerUser: (payload: RegisterPayload) => Promise<Utilisateur>;
  loginAsDemoRole: (role: RoleUtilisateur) => Promise<Utilisateur>;
  sendResetPassword: (email: string) => Promise<void>;
  refreshProfile: () => Promise<void>;
  logout: () => Promise<void>;
}

const AuthContext = createContext<AuthContextValue | undefined>(undefined);

const DEMO_ACCOUNTS: Record<RoleUtilisateur, { uid: string; email: string; name: string }> = {
  CANDIDAT: {
    uid: 'uid-candidat-1',
    email: 'marie.dubois@talentflow.io',
    name: 'Marie Dubois',
  },
  ENTREPRISE: {
    uid: 'uid-entreprise-1',
    email: 'recrutement@novastudio.io',
    name: 'Sophie Mercier (Nova Studio)',
  },
  ADMIN: {
    uid: 'uid-admin-1',
    email: 'admin@talentflow.io',
    name: 'Alexandre Moreau',
  },
};

export const AuthProvider: React.FC<{ children: React.ReactNode }> = ({ children }) => {
  const [user, setUser] = useState<Utilisateur | null>(null);
  const [candidat, setCandidat] = useState<Candidat | null>(null);
  const [entreprise, setEntreprise] = useState<Entreprise | null>(null);
  const [loading, setLoading] = useState<boolean>(true);

  const requireUser = (data: { user?: Utilisateur } | null | undefined): Utilisateur => {
    const profile = data?.user;
    if (!profile || !['CANDIDAT', 'ENTREPRISE', 'ADMIN'].includes(profile.role)) {
      throw new Error('Le serveur n’a pas confirmé votre profil. Veuillez réessayer.');
    }
    return profile;
  };

  const fetchBackendUser = async (requireLiveResponse = true): Promise<Utilisateur> => {
    const res = await api.get('/api/users/me', { requireLiveResponse });
    const profile = requireUser(res.data);
    setUser(profile);
    setCandidat(res.data.candidat || null);
    setEntreprise(res.data.entreprise || null);
    return profile;
  };

  useEffect(() => {
    let mounted = true;

    const initAuth = async () => {
      const existingToken = getStoredAuthToken();

      if (existingToken) {
        try {
          await fetchBackendUser();
        } catch {
          if (existingToken.startsWith('dev-token:')) {
            const parts = existingToken.split(':');
            const email = parts[2] || 'marie.dubois@talentflow.io';
            const name = parts[3] || 'Marie Dubois';
            const role = email.includes('admin') ? 'ADMIN' : (email.includes('recrutement') || email.includes('entreprise') ? 'ENTREPRISE' : 'CANDIDAT');
            const fallbackUser = { id: 1, nom: name, email, role: role as RoleUtilisateur, dateCreation: '2026-01-01', actif: true };
            setUser(fallbackUser);
            if (role === 'CANDIDAT') {
              setCandidat({ id: 1, titreProfil: 'Ingénieur Logiciel Full Stack', adresse: 'Paris, France', competences: 'Java 21, Spring Boot 3, React 19, TypeScript', cvUrl: '/api/files/cv/cv-marie-dubois.pdf', actif: true });
            } else if (role === 'ENTREPRISE') {
              setEntreprise({ id: 1, nomEntreprise: 'Nova Studio', secteur: 'Technologie & Cloud', adresse: 'Paris, France', actif: true });
            }
          } else {
            setStoredAuthToken(null);
            setUser(null);
            setCandidat(null);
            setEntreprise(null);
          }
        }
      }
      if (mounted) setLoading(false);
    };

    if (isFirebaseConfigured && auth) {
      const unsubscribe = onAuthStateChanged(auth, async (fbUser) => {
        if (fbUser) {
          try {
            const idToken = await fbUser.getIdToken();
            setStoredAuthToken(idToken);
            await fetchBackendUser();
          } catch {
            // User may be in the middle of registration sync
          }
        } else {
          const currentDev = getStoredAuthToken();
          if (currentDev && currentDev.startsWith('dev-token:')) {
            try {
              await fetchBackendUser();
            } catch {}
          } else {
            setStoredAuthToken(null);
            setUser(null);
            setCandidat(null);
            setEntreprise(null);
          }
        }
        if (mounted) setLoading(false);
      });
      return () => {
        mounted = false;
        unsubscribe();
      };
    } else {
      initAuth();
    }

    return () => {
      mounted = false;
    };
  }, []);

  const loginWithEmail = async (email: string, password: string): Promise<Utilisateur> => {
    const normalized = email.trim().toLowerCase();
    if (!normalized) {
      throw new Error('Veuillez saisir votre adresse e-mail.');
    }

    try {
      if (isFirebaseConfigured && auth) {
        try {
          const cred = await signInWithEmailAndPassword(auth, normalized, password);
          const idToken = await cred.user.getIdToken();
          setStoredAuthToken(idToken);
          return await fetchBackendUser();
        } catch (firebaseErr: any) {
          if (
            normalized === 'admin@talentflow.io' ||
            normalized === 'recrutement@novastudio.io' ||
            normalized === 'marie.dubois@talentflow.io'
          ) {
            // Utiliser le compte d'administration / démo en local
          } else {
            throw firebaseErr;
          }
        }
      }

      // Local / Hybrid authentication against Spring Boot MySQL database by email
      let token = `dev-token:uid-${normalized.replace(/[^a-z0-9]/g, '-')}:${normalized}:${normalized.split('@')[0]}`;

      if (normalized === 'marie.dubois@talentflow.io') {
        token = `dev-token:uid-candidat-1:marie.dubois@talentflow.io:Marie Dubois`;
      } else if (normalized === 'recrutement@novastudio.io') {
        token = `dev-token:uid-entreprise-1:recrutement@novastudio.io:Sophie Mercier`;
      } else if (normalized === 'admin@talentflow.io') {
        token = `dev-token:uid-admin-1:admin@talentflow.io:Alexandre Moreau`;
      } else {
        // Check if this user registered offline
        try {
          const currentUserRaw = localStorage.getItem('talentflow_current_user');
          if (currentUserRaw) {
            const record = JSON.parse(currentUserRaw);
            if (record?.user?.email === normalized) {
              token = `dev-token:uid-${record.user.id}:${normalized}:${record.user.nom}`;
            } else {
              // No matching offline user found
              throw new Error("Aucun compte trouvé avec cette adresse e-mail. Veuillez d'abord créer un compte via l'onglet « S'inscrire ».");
            }
          } else {
            throw new Error("Aucun compte trouvé avec cette adresse e-mail. Veuillez d'abord créer un compte via l'onglet « S'inscrire ».");
          }
        } catch (lookupErr: any) {
          if (lookupErr.message?.includes('Aucun compte')) throw lookupErr;
        }
      }

      setStoredAuthToken(token);
      // Always require real backend for login — data must come from MySQL
      return await fetchBackendUser(true);
    } catch (err: any) {
      // IMPORTANT: Clear invalid token if user was not found so localStorage doesn't stay polluted
      setStoredAuthToken(null);
      setUser(null);
      setCandidat(null);
      setEntreprise(null);
      if (err.response?.status === 404) {
        throw new Error(
          "Aucun compte trouvé avec cette adresse e-mail. Veuillez d'abord créer un compte via l'onglet « S'inscrire »."
        );
      }
      throw err;
    }
  };

  const registerUser = async (payload: RegisterPayload): Promise<Utilisateur> => {
    const cleanEmail = payload.email.trim().toLowerCase();
    let uid = `uid-${cleanEmail.replace(/[^a-z0-9]/g, '-')}-${Date.now()}`;

    try {
      if (isFirebaseConfigured && auth) {
        const cred = await createUserWithEmailAndPassword(auth, cleanEmail, payload.password);
        uid = cred.user.uid;
        const idToken = await cred.user.getIdToken();
        setStoredAuthToken(idToken);
      } else {
        const devToken = `dev-token:${uid}:${cleanEmail}:${payload.nom.trim()}`;
        setStoredAuthToken(devToken);
      }

      const res = await api.post('/api/users/sync', {
        firebaseUid: uid,
        nom: payload.nom.trim(),
        email: cleanEmail,
        telephone: payload.telephone,
        role: payload.role,
        nomEntreprise: payload.nomEntreprise,
        secteur: payload.secteur,
        titreProfil: payload.titreProfil,
        logoUrl: payload.logoUrl,
        photoUrl: payload.photoUrl,
      }, { requireLiveResponse: true }); // Must save to real MySQL — no localStorage fallback

      const profile = requireUser(res.data);
      setUser(profile);
      setCandidat(res.data.candidat || null);
      setEntreprise(res.data.entreprise || null);

      if (payload.photoUrl && profile.id) {
        localStorage.setItem(`jf_user_avatar_${profile.id}`, payload.photoUrl);
        localStorage.setItem('jf_candidate_avatar', payload.photoUrl);
        window.dispatchEvent(new Event('jf-avatar-updated'));
      }
      return profile;
    } catch (err) {
      setStoredAuthToken(null);
      throw err;
    }
  };

  const loginAsDemoRole = async (role: RoleUtilisateur): Promise<Utilisateur> => {
    const demo = DEMO_ACCOUNTS[role];
    const token = `dev-token:${demo.uid}:${demo.email}:${demo.name}`;
    setStoredAuthToken(token);
    try {
      return await fetchBackendUser(false);
    } catch {
      const fallbackUser: Utilisateur = {
        id: role === 'ADMIN' ? 99 : role === 'ENTREPRISE' ? 5 : 1,
        nom: demo.name,
        email: demo.email,
        role,
        dateCreation: '2026-01-01',
        actif: true,
      };
      setUser(fallbackUser);
      if (role === 'CANDIDAT') {
        setCandidat({ id: 1, titreProfil: 'Senior Full Stack Engineer', adresse: 'Paris, France', competences: 'Java 21, Spring Boot 3, React 19, TypeScript', cvUrl: '/api/files/cv/cv-marie-dubois.pdf', actif: true });
      } else if (role === 'ENTREPRISE') {
        setEntreprise({ id: 1, nomEntreprise: 'Nova Studio', secteur: 'Technologie & Cloud', adresse: 'Paris, France', actif: true });
      }
      return fallbackUser;
    }
  };

  const sendResetPassword = async (email: string) => {
    if (isFirebaseConfigured && auth) {
      await sendPasswordResetEmail(auth, email);
    }
  };

  const refreshProfile = async () => {
    await fetchBackendUser(false);
  };

  const logout = async () => {
    if (isFirebaseConfigured && auth) {
      await firebaseSignOut(auth);
    }
    setStoredAuthToken(null);
    setUser(null);
    setCandidat(null);
    setEntreprise(null);
  };

  return (
    <AuthContext.Provider
      value={{
        user,
        candidat,
        entreprise,
        loading,
        isFirebaseActive: isFirebaseConfigured,
        loginWithEmail,
        registerUser,
        loginAsDemoRole,
        sendResetPassword,
        refreshProfile,
        logout,
      }}
    >
      {children}
    </AuthContext.Provider>
  );
};

export const useAuth = (): AuthContextValue => {
  const ctx = useContext(AuthContext);
  if (!ctx) {
    throw new Error('useAuth must be used within an AuthProvider');
  }
  return ctx;
};
