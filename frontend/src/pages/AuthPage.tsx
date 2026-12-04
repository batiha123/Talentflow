import React, { useEffect, useState } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import {
  professionalToast as toast,
  showProfessionalErrorModal,
  showProfessionalSuccessModal,
} from '../services/alertService';
import { useAuth } from '../contexts/AuthContext';
import { RoleUtilisateur } from '../types';
import api from '../services/api';

const CANDIDATE_PHOTO_PRESETS = [
  '/images/resource/candidate-1.png',
  '/images/resource/candidate-2.png',
  '/images/resource/candidate-3.png',
  '/images/resource/candidate-4.png',
];

const COMPANY_LOGO_PRESETS = [
  '/images/resource/company-logo/1-3.png',
  '/images/resource/company-logo/3-1.png',
  '/images/resource/company-1.png',
  '/images/resource/company-2.png',
];

export const AuthPage: React.FC = () => {
  const [searchParams] = useSearchParams();
  const initialMode = searchParams.get('mode') === 'register' ? 'register' : 'login';
  const initialRole = searchParams.get('role') === 'ENTREPRISE' ? 'ENTREPRISE' : 'CANDIDAT';

  const [mode, setMode] = useState<'login' | 'register'>(initialMode);
  const [role, setRole] = useState<'CANDIDAT' | 'ENTREPRISE'>(initialRole);
  const [loading, setLoading] = useState(false);

  const [email, setEmail] = useState('');
  const [password, setPassword] = useState('');
  const [nom, setNom] = useState('');
  const [telephone, setTelephone] = useState('');
  const [nomEntreprise, setNomEntreprise] = useState('');
  const [secteur, setSecteur] = useState('');
  const [titreProfil, setTitreProfil] = useState('');
  const [logoUrl, setLogoUrl] = useState('');
  const [photoUrl, setPhotoUrl] = useState('');
  const [uploadingImage, setUploadingImage] = useState(false);

  // Email OTP verification state for registration
  const [verificationCode, setVerificationCode] = useState('');
  const [codeSent, setCodeSent] = useState(false);
  const [emailVerified, setEmailVerified] = useState(false);
  const [sendingCode, setSendingCode] = useState(false);
  const [verifyingCode, setVerifyingCode] = useState(false);
  const [resendCooldown, setResendCooldown] = useState(0);

  const { loginWithEmail, registerUser, sendVerificationCode, verifyEmailCode } = useAuth();
  const navigate = useNavigate();

  useEffect(() => {
    if (resendCooldown <= 0) return;
    const timer = setInterval(() => {
      setResendCooldown((prev) => (prev > 0 ? prev - 1 : 0));
    }, 1000);
    return () => clearInterval(timer);
  }, [resendCooldown]);

  const handleImageUpload = async (file: File, type: 'logo' | 'photo') => {
    if (!file) return;
    setUploadingImage(true);
    try {
      const formData = new FormData();
      formData.append('file', file);
      const res = await api.post(`/api/files/upload-public?type=${type}`, formData, {
        headers: { 'Content-Type': 'multipart/form-data' },
      });
      if (res.data?.url) {
        if (type === 'logo') setLogoUrl(res.data.url);
        else setPhotoUrl(res.data.url);
        toast.success(type === 'logo' ? 'Logo téléversé avec succès !' : 'Photo de profil téléversée !');
      }
    } catch (err: any) {
      toast.error(err?.message || 'Impossible de téléverser le fichier.');
    } finally {
      setUploadingImage(false);
    }
  };

  useEffect(() => {
    setMode(searchParams.get('mode') === 'register' ? 'register' : 'login');
    if (searchParams.get('role') === 'ENTREPRISE') {
      setRole('ENTREPRISE');
    } else if (searchParams.get('role') === 'CANDIDAT') {
      setRole('CANDIDAT');
    }
  }, [searchParams]);

  const redirectByRole = (r: RoleUtilisateur) => {
    if (r === 'ADMIN') navigate('/admin');
    else if (r === 'ENTREPRISE') navigate('/entreprise');
    else navigate('/candidat');
  };

  const handleEmailChange = (val: string) => {
    setEmail(val);
    if (emailVerified || codeSent) {
      setEmailVerified(false);
      setCodeSent(false);
      setVerificationCode('');
    }
  };

  const handleSendCode = async () => {
    const clean = email.trim().toLowerCase();
    if (!clean || !clean.includes('@')) {
      toast.warning('Veuillez saisir une adresse e-mail valide avant d’envoyer le code.');
      return;
    }
    setSendingCode(true);
    try {
      await sendVerificationCode(clean);
      setCodeSent(true);
      setEmailVerified(false);
      setResendCooldown(30);
      toast.success('Code de vérification à 6 chiffres envoyé à votre adresse e-mail.');
    } catch (err: any) {
      await showProfessionalErrorModal(
        'Envoi du code impossible',
        err,
        'Impossible d’envoyer le code de vérification.'
      );
    } finally {
      setSendingCode(false);
    }
  };

  const handleVerifyCode = async () => {
    if (!/^\d{6}$/.test(verificationCode.trim())) {
      toast.warning('Veuillez saisir le code exact à 6 chiffres reçu par e-mail.');
      return;
    }
    setVerifyingCode(true);
    try {
      await verifyEmailCode(email, verificationCode);
      setEmailVerified(true);
      toast.success('Adresse e-mail vérifiée ! Vous pouvez maintenant finaliser votre inscription.');
    } catch (err: any) {
      setEmailVerified(false);
      await showProfessionalErrorModal(
        'Code invalide',
        err,
        'Le code saisi est incorrect ou expiré.'
      );
    } finally {
      setVerifyingCode(false);
    }
  };

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    if (mode === 'register' && !emailVerified) {
      toast.warning('Veuillez d’abord vérifier votre adresse e-mail avec le code à 6 chiffres.');
      return;
    }
    setLoading(true);
    try {
      if (mode === 'login') {
        const u = await loginWithEmail(email, password);
        await showProfessionalSuccessModal(
          `Bienvenue, ${u.nom} !`,
          `Vous êtes connecté à votre espace ${u.role}.`
        );
        redirectByRole(u.role);
      } else {
        const u = await registerUser({
          nom,
          email,
          password,
          verificationCode,
          telephone,
          role,
          nomEntreprise: role === 'ENTREPRISE' ? nomEntreprise : undefined,
          secteur: role === 'ENTREPRISE' ? secteur || undefined : undefined,
          titreProfil: role === 'CANDIDAT' ? titreProfil || undefined : undefined,
          logoUrl: role === 'ENTREPRISE' ? logoUrl || undefined : undefined,
          photoUrl: role === 'CANDIDAT' ? photoUrl || undefined : undefined,
        });
        await showProfessionalSuccessModal(
          'Compte créé avec succès !',
          `Votre espace ${u.role} est prêt, ${u.nom}.`
        );
        redirectByRole(u.role);
      }
    } catch (err: any) {
      await showProfessionalErrorModal(
        mode === 'login' ? 'Connexion impossible' : 'Inscription incomplète',
        err,
        'Veuillez vérifier votre adresse e-mail et votre mot de passe.'
      );
    } finally {
      setLoading(false);
    }
  };

  return (
    <section className="ls-section" style={{ background: '#f5f7fc', padding: '60px 0' }}>
      <div className="auto-container">
        <div className="row justify-content-center">
          <div className="col-lg-7 col-md-10 col-sm-12">
            <div
              className="login-form default-form"
              style={{
                background: '#ffffff',
                borderRadius: '12px',
                boxShadow: '0 6px 15px rgba(64, 79, 104, 0.05)',
              }}
            >
              <div className="form-inner">
                <h3>
                  {mode === 'login' ? 'Connexion à TalentFlow' : 'Créer un compte sur TalentFlow'}
                </h3>

                {/* Switch Login / Register */}
                <div style={{ display: 'flex', gap: '10px', marginBottom: '25px' }}>
                  <button
                    type="button"
                    onClick={() => setMode('login')}
                    className={`theme-btn ${
                      mode === 'login' ? 'btn-style-one' : 'btn-style-three'
                    }`}
                  >
                    Se connecter
                  </button>
                  <button
                    type="button"
                    onClick={() => setMode('register')}
                    className={`theme-btn ${
                      mode === 'register' ? 'btn-style-one' : 'btn-style-three'
                    }`}
                  >
                    S’inscrire
                  </button>
                </div>

                {mode === 'register' && (
                  <div style={{ display: 'flex', gap: '12px', marginBottom: '20px' }}>
                    <button
                      type="button"
                      onClick={() => setRole('CANDIDAT')}
                      className={`theme-btn ${
                        role === 'CANDIDAT' ? 'btn-style-four' : 'btn-style-three'
                      }`}
                      style={{ flex: 1 }}
                    >
                      <i className="la la-user"></i> Candidat
                    </button>
                    <button
                      type="button"
                      onClick={() => setRole('ENTREPRISE')}
                      className={`theme-btn ${
                        role === 'ENTREPRISE' ? 'btn-style-four' : 'btn-style-three'
                      }`}
                      style={{ flex: 1 }}
                    >
                      <i className="la la-briefcase"></i> Entreprise
                    </button>
                  </div>
                )}

                <form onSubmit={handleSubmit}>
                  {mode === 'register' && (
                    <>
                      <div className="form-group">
                        <label>Nom complet *</label>
                        <input
                          type="text"
                          required
                          minLength={2}
                          value={nom}
                          onChange={(e) => setNom(e.target.value)}
                          placeholder="Votre nom et prénom"
                        />
                      </div>

                      <div className="form-group">
                        <label>Numéro de téléphone</label>
                        <input
                          type="text"
                          value={telephone}
                          onChange={(e) => setTelephone(e.target.value)}
                          placeholder="+33 6 12 34 56 78"
                        />
                      </div>

                      {role === 'ENTREPRISE' ? (
                        <>
                          <div className="row">
                            <div className="form-group col-md-6">
                              <label>Nom de l’entreprise *</label>
                              <input
                                type="text"
                                required
                                value={nomEntreprise}
                                onChange={(e) => setNomEntreprise(e.target.value)}
                                placeholder="Nom de votre société"
                              />
                            </div>
                            <div className="form-group col-md-6">
                              <label>Secteur d’activité</label>
                              <input
                                type="text"
                                value={secteur}
                                onChange={(e) => setSecteur(e.target.value)}
                                placeholder="Informatique, Finance..."
                              />
                            </div>
                          </div>

                          {/* Logo de l'entreprise */}
                          <div className="form-group" style={{ background: '#f8fafc', padding: '16px', borderRadius: '10px', border: '1px solid #e2e8f0', marginBottom: '20px' }}>
                            <label style={{ fontWeight: 700, color: '#1e293b', marginBottom: '8px', display: 'flex', alignItems: 'center', gap: '8px' }}>
                              🏢 Logo de l’entreprise
                              <span style={{ fontSize: '12px', color: '#64748b', fontWeight: 400 }}>(téléversez un logo ou choisissez un modèle)</span>
                            </label>
                            <div style={{ display: 'flex', alignItems: 'center', gap: '16px', flexWrap: 'wrap', marginBottom: '12px' }}>
                              <div style={{ width: '64px', height: '64px', borderRadius: '10px', border: '2px dashed #cbd5e1', background: '#ffffff', display: 'flex', alignItems: 'center', justifyContent: 'center', overflow: 'hidden' }}>
                                {logoUrl ? (
                                  <img src={logoUrl} alt="Logo Entreprise" style={{ width: '100%', height: '100%', objectFit: 'contain' }} />
                                ) : (
                                  <span style={{ fontSize: '24px' }}>🏢</span>
                                )}
                              </div>
                              <div style={{ flex: 1, minWidth: '200px' }}>
                                <label className="theme-btn btn-style-three" style={{ cursor: 'pointer', padding: '8px 16px', fontSize: '13px', display: 'inline-flex', alignItems: 'center', gap: '6px', marginBottom: '6px' }}>
                                  {uploadingImage ? 'Téléversement...' : '📁 Téléverser un logo'}
                                  <input
                                    type="file"
                                    accept="image/*"
                                    style={{ display: 'none' }}
                                    onChange={(e) => {
                                      const file = e.target.files?.[0];
                                      if (file) handleImageUpload(file, 'logo');
                                    }}
                                  />
                                </label>
                                <input
                                  type="text"
                                  value={logoUrl}
                                  onChange={(e) => setLogoUrl(e.target.value)}
                                  placeholder="Ou collez l’URL du logo (https://...)"
                                  style={{ fontSize: '12px', padding: '8px 12px', height: 'auto', background: '#fff' }}
                                />
                              </div>
                            </div>
                            <div style={{ display: 'flex', alignItems: 'center', gap: '8px', flexWrap: 'wrap' }}>
                              <span style={{ fontSize: '12px', color: '#64748b', fontWeight: 500 }}>Logos suggérés :</span>
                              {COMPANY_LOGO_PRESETS.map((preset, idx) => (
                                <button
                                  key={idx}
                                  type="button"
                                  onClick={() => setLogoUrl(preset)}
                                  style={{
                                    width: '36px',
                                    height: '36px',
                                    borderRadius: '8px',
                                    border: logoUrl === preset ? '2px solid #2563eb' : '1px solid #cbd5e1',
                                    background: '#fff',
                                    padding: '3px',
                                    cursor: 'pointer',
                                  }}
                                  title={`Logo #${idx + 1}`}
                                >
                                  <img src={preset} alt="preset logo" style={{ width: '100%', height: '100%', objectFit: 'contain' }} />
                                </button>
                              ))}
                            </div>
                          </div>
                        </>
                      ) : (
                        <>
                          <div className="form-group">
                            <label>Titre professionnel</label>
                            <input
                              type="text"
                              value={titreProfil}
                              onChange={(e) => setTitreProfil(e.target.value)}
                              placeholder="Ex: Développeur Full Stack Java / React"
                            />
                          </div>

                          {/* Photo de profil Candidat */}
                          <div className="form-group" style={{ background: '#f8fafc', padding: '16px', borderRadius: '10px', border: '1px solid #e2e8f0', marginBottom: '20px' }}>
                            <label style={{ fontWeight: 700, color: '#1e293b', marginBottom: '8px', display: 'flex', alignItems: 'center', gap: '8px' }}>
                              👤 Photo de profil
                              <span style={{ fontSize: '12px', color: '#64748b', fontWeight: 400 }}>(téléversez une photo ou choisissez un avatar)</span>
                            </label>
                            <div style={{ display: 'flex', alignItems: 'center', gap: '16px', flexWrap: 'wrap', marginBottom: '12px' }}>
                              <div style={{ width: '64px', height: '64px', borderRadius: '50%', border: '2px dashed #cbd5e1', background: '#ffffff', display: 'flex', alignItems: 'center', justifyContent: 'center', overflow: 'hidden' }}>
                                {photoUrl ? (
                                  <img src={photoUrl} alt="Photo Candidat" style={{ width: '100%', height: '100%', objectFit: 'cover' }} />
                                ) : (
                                  <span style={{ fontSize: '24px' }}>👤</span>
                                )}
                              </div>
                              <div style={{ flex: 1, minWidth: '200px' }}>
                                <label className="theme-btn btn-style-three" style={{ cursor: 'pointer', padding: '8px 16px', fontSize: '13px', display: 'inline-flex', alignItems: 'center', gap: '6px', marginBottom: '6px' }}>
                                  {uploadingImage ? 'Téléversement...' : '📷 Téléverser une photo'}
                                  <input
                                    type="file"
                                    accept="image/*"
                                    style={{ display: 'none' }}
                                    onChange={(e) => {
                                      const file = e.target.files?.[0];
                                      if (file) handleImageUpload(file, 'photo');
                                    }}
                                  />
                                </label>
                                <input
                                  type="text"
                                  value={photoUrl}
                                  onChange={(e) => setPhotoUrl(e.target.value)}
                                  placeholder="Ou collez l’URL de votre photo (https://...)"
                                  style={{ fontSize: '12px', padding: '8px 12px', height: 'auto', background: '#fff' }}
                                />
                              </div>
                            </div>
                            <div style={{ display: 'flex', alignItems: 'center', gap: '8px', flexWrap: 'wrap' }}>
                              <span style={{ fontSize: '12px', color: '#64748b', fontWeight: 500 }}>Avatars suggérés :</span>
                              {CANDIDATE_PHOTO_PRESETS.map((preset, idx) => (
                                <button
                                  key={idx}
                                  type="button"
                                  onClick={() => setPhotoUrl(preset)}
                                  style={{
                                    width: '36px',
                                    height: '36px',
                                    borderRadius: '50%',
                                    border: photoUrl === preset ? '2px solid #2563eb' : '1px solid #cbd5e1',
                                    background: '#fff',
                                    padding: '2px',
                                    cursor: 'pointer',
                                    overflow: 'hidden',
                                  }}
                                  title={`Avatar #${idx + 1}`}
                                >
                                  <img src={preset} alt="preset avatar" style={{ width: '100%', height: '100%', objectFit: 'cover', borderRadius: '50%' }} />
                                </button>
                              ))}
                            </div>
                          </div>
                        </>
                      )}
                    </>
                  )}

                  <div className="form-group">
                    <label>Adresse e-mail *</label>
                    <div style={{ display: 'flex', gap: '8px', flexWrap: 'wrap' }}>
                      <input
                        type="email"
                        required
                        value={email}
                        onChange={(e) => handleEmailChange(e.target.value)}
                        placeholder="exemple@domaine.fr"
                        style={{ flex: 1, minWidth: '200px' }}
                      />
                      {mode === 'register' && (
                        <button
                          type="button"
                          onClick={handleSendCode}
                          disabled={sendingCode || resendCooldown > 0 || !email.trim()}
                          className="theme-btn btn-style-three"
                          style={{
                            padding: '10px 16px',
                            fontSize: '13px',
                            fontWeight: 700,
                            whiteSpace: 'nowrap',
                            cursor: sendingCode || resendCooldown > 0 ? 'not-allowed' : 'pointer',
                          }}
                        >
                          {sendingCode
                            ? 'Envoi...'
                            : resendCooldown > 0
                            ? `Renvoyer (${resendCooldown}s)`
                            : codeSent
                            ? 'Renvoyer le code'
                            : 'Envoyer le code'}
                        </button>
                      )}
                    </div>
                  </div>

                  {mode === 'register' && codeSent && (
                    <div
                      className="form-group"
                      style={{
                        background: emailVerified ? '#f0fdf4' : '#eff6ff',
                        border: `1px solid ${emailVerified ? '#86efac' : '#93c5fd'}`,
                        borderRadius: '10px',
                        padding: '14px',
                        marginBottom: '20px',
                      }}
                    >
                      <label style={{ fontWeight: 700, color: emailVerified ? '#15803d' : '#1e40af', marginBottom: '8px', display: 'block' }}>
                        {emailVerified
                          ? '✓ Adresse e-mail vérifiée'
                          : 'Code de vérification reçu par e-mail (6 chiffres) *'}
                      </label>
                      {!emailVerified && (
                        <div style={{ display: 'flex', gap: '8px', flexWrap: 'wrap' }}>
                          <input
                            type="text"
                            inputMode="numeric"
                            maxLength={6}
                            value={verificationCode}
                            onChange={(e) => setVerificationCode(e.target.value.replace(/\D/g, '').slice(0, 6))}
                            placeholder="Ex: 482910"
                            style={{
                              flex: 1,
                              minWidth: '160px',
                              letterSpacing: '4px',
                              fontWeight: 700,
                              background: '#ffffff',
                            }}
                          />
                          <button
                            type="button"
                            onClick={handleVerifyCode}
                            disabled={verifyingCode || verificationCode.length !== 6}
                            className="theme-btn btn-style-one"
                            style={{
                              padding: '10px 18px',
                              fontSize: '13px',
                              cursor: verifyingCode || verificationCode.length !== 6 ? 'not-allowed' : 'pointer',
                            }}
                          >
                            {verifyingCode ? 'Vérification...' : 'Vérifier le code'}
                          </button>
                        </div>
                      )}
                    </div>
                  )}

                  <div className="form-group">
                    <label>Mot de passe *</label>
                    <input
                      type="password"
                      required
                      minLength={6}
                      value={password}
                      onChange={(e) => setPassword(e.target.value)}
                      placeholder="Minimum 6 caractères"
                    />
                  </div>

                  <div className="form-group">
                    <button
                      className="theme-btn btn-style-one"
                      type="submit"
                      disabled={loading || (mode === 'register' && !emailVerified)}
                      style={{
                        width: '100%',
                        opacity: loading || (mode === 'register' && !emailVerified) ? 0.65 : 1,
                        cursor: loading || (mode === 'register' && !emailVerified) ? 'not-allowed' : 'pointer',
                      }}
                    >
                      {loading
                        ? 'Chargement...'
                        : mode === 'login'
                        ? 'Se connecter'
                        : emailVerified
                        ? 'Créer mon compte'
                        : 'Vérifiez votre e-mail pour créer le compte'}
                    </button>
                  </div>
                </form>
              </div>
            </div>
          </div>
        </div>
      </div>
    </section>
  );
};
