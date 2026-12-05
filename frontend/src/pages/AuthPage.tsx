import React, { useEffect, useState } from 'react';
import { useNavigate, useSearchParams } from 'react-router-dom';
import Swal from 'sweetalert2';
import {
  professionalToast as toast,
  showProfessionalErrorModal,
  showProfessionalSuccessModal,
} from '../services/alertService';
import { useAuth } from '../contexts/AuthContext';
import { RoleUtilisateur } from '../types';
import api, { resolveFileUrl } from '../services/api';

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
  const [confirmPassword, setConfirmPassword] = useState('');
  const [nom, setNom] = useState('');
  const [telephone, setTelephone] = useState('');
  const [nomEntreprise, setNomEntreprise] = useState('');
  const [secteur, setSecteur] = useState('');
  const [titreProfil, setTitreProfil] = useState('');
  const [logoUrl, setLogoUrl] = useState('');
  const [photoUrl, setPhotoUrl] = useState('');
  const [uploadingImage, setUploadingImage] = useState(false);

  // 2-step registration flow: 'form' -> 'verify'
  const [registerStep, setRegisterStep] = useState<'form' | 'verify'>('form');
  const [verificationCode, setVerificationCode] = useState('');
  const [sendingCode, setSendingCode] = useState(false);
  const [resendCooldown, setResendCooldown] = useState(0);

  const { loginWithEmail, registerUser, sendVerificationCode, verifyEmailCode, sendResetPassword } = useAuth();
  const navigate = useNavigate();

  const handleForgotPassword = async () => {
    const { value: resetEmail, isConfirmed } = await Swal.fire({
      title: 'Mot de passe oublié ?',
      text: 'Saisissez votre adresse e-mail pour recevoir un code de réinitialisation à 6 chiffres.',
      input: 'email',
      inputValue: email.trim(),
      inputPlaceholder: 'exemple@domaine.fr',
      showCancelButton: true,
      confirmButtonText: 'Envoyer le code',
      cancelButtonText: 'Annuler',
      confirmButtonColor: '#1967d2',
      inputValidator: (value) => {
        if (!value || !/^[^\s@]+@[^\s@]+\.[^\s@]+$/.test(value.trim())) {
          return 'Veuillez saisir une adresse e-mail valide.';
        }
        return null;
      },
    });
    if (!isConfirmed || !resetEmail) return;

    const cleanEmail = String(resetEmail).trim().toLowerCase();
    try {
      await sendResetPassword(cleanEmail);
    } catch (err: any) {
      await showProfessionalErrorModal(
        'Envoi impossible',
        err,
        'Impossible d’envoyer le code de réinitialisation.'
      );
      return;
    }

    const { value: formVal, isConfirmed: confirmedReset } = await Swal.fire({
      title: 'Nouveau mot de passe',
      html: `
        <div style="text-align:left;display:flex;flex-direction:column;gap:10px;">
          <p style="margin:0;font-size:13px;color:#64748b;">Un code à 6 chiffres a été envoyé à <strong>${cleanEmail.replace(/&/g, '&amp;').replace(/</g, '&lt;').replace(/>/g, '&gt;')}</strong>.</p>
          <div>
            <label style="display:block;font-size:12px;font-weight:700;margin-bottom:4px;">Code reçu par e-mail (6 chiffres) *</label>
            <input id="swal-reset-code" type="text" maxlength="6" class="swal2-input" style="margin:0;width:100%;text-align:center;letter-spacing:6px;font-weight:700;" placeholder="000000" />
          </div>
          <div>
            <label style="display:block;font-size:12px;font-weight:700;margin-bottom:4px;">Nouveau mot de passe (min. 6 caractères) *</label>
            <input id="swal-reset-pass" type="password" class="swal2-input" style="margin:0;width:100%;" placeholder="Nouveau mot de passe" />
          </div>
          <div>
            <label style="display:block;font-size:12px;font-weight:700;margin-bottom:4px;">Confirmer le mot de passe *</label>
            <input id="swal-reset-pass2" type="password" class="swal2-input" style="margin:0;width:100%;" placeholder="Confirmez le mot de passe" />
          </div>
        </div>
      `,
      showCancelButton: true,
      confirmButtonText: 'Réinitialiser',
      cancelButtonText: 'Annuler',
      confirmButtonColor: '#1967d2',
      preConfirm: () => {
        const code = (document.getElementById('swal-reset-code') as HTMLInputElement | null)?.value?.trim() || '';
        const p1 = (document.getElementById('swal-reset-pass') as HTMLInputElement | null)?.value || '';
        const p2 = (document.getElementById('swal-reset-pass2') as HTMLInputElement | null)?.value || '';
        if (!/^\d{6}$/.test(code)) {
          Swal.showValidationMessage('Le code doit contenir exactement 6 chiffres.');
          return false;
        }
        if (!/^(?=.*[A-Z])(?=.*[a-z])(?=.*\d).{8,128}$/.test(p1)) {
          Swal.showValidationMessage('Mot de passe trop faible : 8+ caractères, 1 majuscule, 1 minuscule et 1 chiffre.');
          return false;
        }
        if (p1 !== p2) {
          Swal.showValidationMessage('Les mots de passe ne correspondent pas.');
          return false;
        }
        return { code, newPassword: p1 };
      },
    });
    if (!confirmedReset || !formVal) return;

    try {
      await api.post(
        '/api/auth/reset-password',
        { email: cleanEmail, code: formVal.code, newPassword: formVal.newPassword },
        { requireLiveResponse: true }
      );
      setEmail(cleanEmail);
      setPassword('');
      await showProfessionalSuccessModal(
        'Mot de passe réinitialisé !',
        'Votre nouveau mot de passe a été enregistré. Vous pouvez maintenant vous connecter.'
      );
    } catch (err: any) {
      await showProfessionalErrorModal(
        'Réinitialisation échouée',
        err,
        'Code incorrect ou expiré.'
      );
    }
  };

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
    setRegisterStep('form');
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

  const switchMode = (nextMode: 'login' | 'register') => {
    setMode(nextMode);
    setRegisterStep('form');
    setVerificationCode('');
  };

  const handleResendCode = async () => {
    const clean = email.trim().toLowerCase();
    if (!clean) return;
    setSendingCode(true);
    try {
      await sendVerificationCode(clean);
      setResendCooldown(30);
      setVerificationCode('');
      toast.success('Un nouveau code à 6 chiffres a été envoyé à votre adresse e-mail.');
    } catch (err: any) {
      await showProfessionalErrorModal(
        'Envoi du code impossible',
        err,
        'Impossible de renvoyer le code de vérification.'
      );
    } finally {
      setSendingCode(false);
    }
  };

  const handleVerifyAndRegister = async (e: React.FormEvent) => {
    e.preventDefault();
    const cleanCode = verificationCode.trim();
    if (!/^\d{6}$/.test(cleanCode)) {
      toast.warning('Veuillez saisir le code exact à 6 chiffres reçu par e-mail.');
      return;
    }
    setLoading(true);
    try {
      await verifyEmailCode(email, cleanCode);
      const u = await registerUser({
        nom,
        email,
        password,
        verificationCode: cleanCode,
        telephone,
        role,
        nomEntreprise: role === 'ENTREPRISE' ? nomEntreprise : undefined,
        secteur: role === 'ENTREPRISE' ? secteur || undefined : undefined,
        titreProfil: role === 'CANDIDAT' ? titreProfil || undefined : undefined,
        logoUrl: role === 'ENTREPRISE' ? logoUrl || undefined : undefined,
        photoUrl: role === 'CANDIDAT' ? photoUrl || undefined : undefined,
      });
      await showProfessionalSuccessModal(
        'Compte vérifié et créé !',
        `Bienvenue ${u.nom} ! Votre espace ${u.role} est prêt.`
      );
      redirectByRole(u.role);
    } catch (err: any) {
      await showProfessionalErrorModal(
        'Vérification échouée',
        err,
        'Le code saisi est incorrect ou expiré.'
      );
    } finally {
      setLoading(false);
    }
  };

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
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
        // Step 1 of registration: validate fields, check unique email & send 6-digit code
        const cleanEmail = email.trim().toLowerCase();
        if (nom.trim().length < 2) {
          toast.warning('Le nom complet doit contenir au moins 2 caractères.');
          return;
        }
        if (role === 'ENTREPRISE' && !nomEntreprise.trim()) {
          toast.warning('Le nom de l’entreprise est obligatoire.');
          return;
        }
        if (telephone.trim()) {
          const compactPhone = telephone.trim().replace(/[\s.\-()]/g, '');
          if (!/^\+?\d{8,15}$/.test(compactPhone)) {
            toast.warning('Numéro de téléphone invalide : saisissez au moins 8 chiffres (ex: 22123456 ou +216 22 123 456).');
            return;
          }
        }
        if (!/^(?=.*[A-Z])(?=.*[a-z])(?=.*\d).{8,128}$/.test(password)) {
          toast.warning('Mot de passe trop faible : minimum 8 caractères, dont 1 majuscule, 1 minuscule et 1 chiffre.');
          return;
        }
        if (password !== confirmPassword) {
          toast.warning('Les deux mots de passe ne correspondent pas.');
          return;
        }

        await sendVerificationCode(cleanEmail, role === 'ENTREPRISE' ? nomEntreprise.trim() : undefined);
        setEmail(cleanEmail);
        setVerificationCode('');
        setResendCooldown(30);
        setRegisterStep('verify');
        toast.success(`Code de vérification envoyé à ${cleanEmail}.`);
      }
    } catch (err: any) {
      await showProfessionalErrorModal(
        mode === 'login' ? 'Connexion impossible' : 'Inscription impossible',
        err,
        mode === 'login'
          ? 'Veuillez vérifier votre adresse e-mail et votre mot de passe.'
          : 'Impossible de continuer l’inscription avec cette adresse e-mail.'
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
                  {mode === 'login'
                    ? 'Connexion à TalentFlow'
                    : registerStep === 'verify'
                    ? 'Vérifiez votre adresse e-mail'
                    : 'Créer un compte sur TalentFlow'}
                </h3>

                {/* Switch Login / Register */}
                <div style={{ display: 'flex', gap: '10px', marginBottom: '25px' }}>
                  <button
                    type="button"
                    onClick={() => switchMode('login')}
                    className={`theme-btn ${
                      mode === 'login' ? 'btn-style-one' : 'btn-style-three'
                    }`}
                  >
                    Se connecter
                  </button>
                  <button
                    type="button"
                    onClick={() => switchMode('register')}
                    className={`theme-btn ${
                      mode === 'register' ? 'btn-style-one' : 'btn-style-three'
                    }`}
                  >
                    S’inscrire
                  </button>
                </div>

                {mode === 'register' && registerStep === 'verify' ? (
                  <form onSubmit={handleVerifyAndRegister}>
                    <div
                      style={{
                        background: '#eff6ff',
                        border: '1px solid #bfdbfe',
                        borderRadius: '12px',
                        padding: '20px',
                        marginBottom: '22px',
                      }}
                    >
                      <div style={{ fontSize: '12px', fontWeight: 700, color: '#2563eb', textTransform: 'uppercase', letterSpacing: '0.6px', marginBottom: '6px' }}>
                        Étape 2 / 2 — Validation de l’e-mail
                      </div>
                      <p style={{ margin: 0, color: '#1e293b', fontSize: '14px', lineHeight: 1.6 }}>
                        Nous avons envoyé un code à <strong>6 chiffres</strong> à{' '}
                        <strong style={{ color: '#1967d2' }}>{email}</strong>.
                        <br />
                        Saisissez-le ci-dessous pour finaliser la création de votre compte{' '}
                        <strong>{role === 'ENTREPRISE' ? 'Entreprise' : 'Candidat'}</strong>.
                      </p>
                    </div>

                    <div className="form-group">
                      <label>Code de vérification (6 chiffres) *</label>
                      <input
                        type="text"
                        inputMode="numeric"
                        autoFocus
                        required
                        maxLength={6}
                        value={verificationCode}
                        onChange={(e) => setVerificationCode(e.target.value.replace(/\D/g, '').slice(0, 6))}
                        placeholder="000000"
                        style={{
                          textAlign: 'center',
                          fontSize: '26px',
                          fontWeight: 800,
                          letterSpacing: '10px',
                          padding: '14px',
                        }}
                      />
                    </div>

                    <div className="form-group">
                      <button
                        className="theme-btn btn-style-one"
                        type="submit"
                        disabled={loading || verificationCode.length !== 6}
                        style={{
                          width: '100%',
                          opacity: loading || verificationCode.length !== 6 ? 0.65 : 1,
                          cursor: loading || verificationCode.length !== 6 ? 'not-allowed' : 'pointer',
                        }}
                      >
                        {loading ? 'Création du compte...' : 'Confirmer et créer mon compte'}
                      </button>
                    </div>

                    <div
                      style={{
                        display: 'flex',
                        justifyContent: 'space-between',
                        alignItems: 'center',
                        flexWrap: 'wrap',
                        gap: '10px',
                        marginTop: '12px',
                      }}
                    >
                      <button
                        type="button"
                        onClick={() => {
                          setRegisterStep('form');
                          setVerificationCode('');
                        }}
                        style={{
                          background: 'none',
                          border: 'none',
                          color: '#64748b',
                          fontSize: '13px',
                          fontWeight: 600,
                          cursor: 'pointer',
                          padding: 0,
                        }}
                      >
                        ← Modifier mes informations / e-mail
                      </button>

                      <button
                        type="button"
                        onClick={handleResendCode}
                        disabled={sendingCode || resendCooldown > 0}
                        style={{
                          background: 'none',
                          border: 'none',
                          color: resendCooldown > 0 ? '#94a3b8' : '#1967d2',
                          fontSize: '13px',
                          fontWeight: 700,
                          cursor: sendingCode || resendCooldown > 0 ? 'not-allowed' : 'pointer',
                          padding: 0,
                        }}
                      >
                        {sendingCode
                          ? 'Envoi...'
                          : resendCooldown > 0
                          ? `Renvoyer le code (${resendCooldown}s)`
                          : 'Renvoyer le code'}
                      </button>
                    </div>
                  </form>
                ) : (
                  <>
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
                                  <img src={resolveFileUrl(logoUrl)} alt="Logo Entreprise" style={{ width: '100%', height: '100%', objectFit: 'contain' }} />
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
                                  <img src={resolveFileUrl(photoUrl)} alt="Photo Candidat" style={{ width: '100%', height: '100%', objectFit: 'cover' }} />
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
                    <input
                      type="email"
                      required
                      value={email}
                      onChange={(e) => setEmail(e.target.value)}
                      placeholder="exemple@domaine.fr"
                    />
                  </div>

                  <div className="form-group">
                    <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: '6px' }}>
                      <label style={{ margin: 0 }}>Mot de passe *</label>
                      {mode === 'login' && (
                        <button
                          type="button"
                          onClick={handleForgotPassword}
                          style={{
                            background: 'none',
                            border: 'none',
                            color: '#1967d2',
                            fontSize: '12px',
                            fontWeight: 600,
                            cursor: 'pointer',
                            padding: 0,
                          }}
                        >
                          Mot de passe oublié ?
                        </button>
                      )}
                    </div>
                    <input
                      type="password"
                      required
                      minLength={mode === 'register' ? 8 : 1}
                      value={password}
                      onChange={(e) => setPassword(e.target.value)}
                      placeholder={
                        mode === 'register'
                          ? 'Min. 8 caractères, 1 majuscule, 1 minuscule, 1 chiffre'
                          : 'Votre mot de passe'
                      }
                    />
                    {mode === 'register' && (
                      <small style={{ color: '#64748b', fontSize: '12px', display: 'block', marginTop: '4px' }}>
                        Requis : au moins 8 caractères, une majuscule (A-Z), une minuscule (a-z) et un chiffre (0-9).
                      </small>
                    )}
                  </div>

                  {mode === 'register' && (
                    <div className="form-group">
                      <label>Confirmer le mot de passe *</label>
                      <input
                        type="password"
                        required
                        minLength={6}
                        value={confirmPassword}
                        onChange={(e) => setConfirmPassword(e.target.value)}
                        placeholder="Retapez votre mot de passe"
                      />
                    </div>
                  )}

                  <div className="form-group">
                    <button
                      className="theme-btn btn-style-one"
                      type="submit"
                      disabled={loading}
                      style={{
                        width: '100%',
                        opacity: loading ? 0.65 : 1,
                        cursor: loading ? 'not-allowed' : 'pointer',
                      }}
                    >
                      {loading
                        ? mode === 'login'
                          ? 'Connexion...'
                          : 'Envoi du code de vérification...'
                        : mode === 'login'
                        ? 'Se connecter'
                        : 'Créer mon compte'}
                    </button>
                  </div>
                </form>
                  </>
                )}
              </div>
            </div>
          </div>
        </div>
      </div>
    </section>
  );
};
