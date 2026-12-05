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
  verificationCode: string;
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
  sendVerificationCode: (email: string, nomEntreprise?: string) => Promise<void>;
  verifyEmailCode: (email: string, code: string) => Promise<void>;
  sendResetPassword: (email: string) => Promise<void>;
  refreshProfile: () => Promise<void>;
  logout: () => Promise<void>;
}

const AuthContext = createContext<AuthContextValue | undefined>(undefined);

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

  const fetchBackendUser = async (): Promise<Utilisateur> => {
    const res = await api.get('/api/users/me', { requireLiveResponse: true });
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
          setStoredAuthToken(null);
          if (mounted) {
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
          const currentToken = getStoredAuthToken();
          if (currentToken) {
            try {
              await fetchBackendUser();
            } catch {
              setStoredAuthToken(null);
              if (mounted) {
                setUser(null);
                setCandidat(null);
                setEntreprise(null);
              }
            }
          } else {
            setStoredAuthToken(null);
            if (mounted) {
              setUser(null);
              setCandidat(null);
              setEntreprise(null);
            }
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

  const sendVerificationCode = async (email: string, nomEntreprise?: string): Promise<void> => {
    const normalized = email.trim().toLowerCase();
    if (!normalized) {
      throw new Error('Veuillez saisir votre adresse e-mail.');
    }
    await api.post(
      '/api/auth/send-verification-code',
      { email: normalized, nomEntreprise: nomEntreprise?.trim() || undefined },
      { requireLiveResponse: true }
    );
  };

  const verifyEmailCode = async (email: string, code: string): Promise<void> => {
    const normalized = email.trim().toLowerCase();
    await api.post(
      '/api/auth/verify-code',
      { email: normalized, code: code.trim() },
      { requireLiveResponse: true }
    );
  };

  const loginWithEmail = async (email: string, password: string): Promise<Utilisateur> => {
    const normalized = email.trim().toLowerCase();
    if (!normalized) {
      throw new Error('Veuillez saisir votre adresse e-mail.');
    }
    if (!password) {
      throw new Error('Veuillez saisir votre mot de passe.');
    }

    try {
      if (isFirebaseConfigured && auth) {
        const cred = await signInWithEmailAndPassword(auth, normalized, password);
        const idToken = await cred.user.getIdToken();
        setStoredAuthToken(idToken);
        return await fetchBackendUser();
      }

      // Live authentication via /api/auth/login (email is unique ID + BCrypt password verification)
      const res = await api.post(
        '/api/auth/login',
        { email: normalized, password },
        { requireLiveResponse: true }
      );
      const profile = requireUser(res.data);
      if (res.data.token) {
        setStoredAuthToken(res.data.token);
      }
      setUser(profile);
      setCandidat(res.data.candidat || null);
      setEntreprise(res.data.entreprise || null);
      return profile;
    } catch (err: any) {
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
      }

      const res = await api.post(
        '/api/users/register',
        {
          firebaseUid: uid,
          nom: payload.nom.trim(),
          email: cleanEmail,
          password: payload.password,
          verificationCode: payload.verificationCode.trim(),
          telephone: payload.telephone,
          role: payload.role,
          nomEntreprise: payload.nomEntreprise,
          secteur: payload.secteur,
          titreProfil: payload.titreProfil,
          logoUrl: payload.logoUrl,
          photoUrl: payload.photoUrl,
        },
        { requireLiveResponse: true }
      );

      const profile = requireUser(res.data);
      if (!isFirebaseConfigured && res.data.token) {
        setStoredAuthToken(res.data.token);
      }
      setUser(profile);
      setCandidat(res.data.candidat || null);
      setEntreprise(res.data.entreprise || null);

      if (payload.photoUrl && profile.id) {
        localStorage.setItem(`jf_user_avatar_${profile.id}`, payload.photoUrl);
        window.dispatchEvent(new Event('jf-avatar-updated'));
      }
      return profile;
    } catch (err) {
      setStoredAuthToken(null);
      setUser(null);
      setCandidat(null);
      setEntreprise(null);
      throw err;
    }
  };

  const sendResetPassword = async (email: string) => {
    const normalized = email.trim().toLowerCase();
    if (!normalized) {
      throw new Error('Veuillez saisir votre adresse e-mail.');
    }
    if (isFirebaseConfigured && auth) {
      await sendPasswordResetEmail(auth, normalized);
      return;
    }
    await api.post('/api/auth/forgot-password', { email: normalized }, { requireLiveResponse: true });
  };

  const refreshProfile = async () => {
    await fetchBackendUser();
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
        sendVerificationCode,
        verifyEmailCode,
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
