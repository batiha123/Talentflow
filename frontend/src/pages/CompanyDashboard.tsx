import React, { useEffect, useState } from 'react';
import { Navigate } from 'react-router-dom';
import Swal from 'sweetalert2';
import {
  BarChart,
  Bar,
  XAxis,
  YAxis,
  Tooltip,
  ResponsiveContainer,
  CartesianGrid,
} from 'recharts';
import {
  professionalToast as toast,
  confirmProfessionalAction,
  showProfessionalSuccessModal,
} from '../services/alertService';
import { useAuth } from '../contexts/AuthContext';
import api, { resolveFileUrl } from '../services/api';
import { Candidature, Entretien, Offre, StatutCandidature, TestTechnique, PassageTest, QuestionDTO, PassageDetailDTO } from '../types';
import { DashboardLayout } from '../layouts/MainLayouts';
import { KpiCard, StatusBadge, formatSalaryRange, getCandidateAvatar } from '../components/SharedComponents';
import { uploadDocumentOrLogo } from '../services/storageService';
import { useLanguage } from '../contexts/LanguageContext';
import {
  downloadInterviewIcs,
  generateFreeMeetingUrl,
  getGoogleMapsUrl,
  getInterviewMode,
  isHttpUrl,
} from '../services/calendarService';

const escapeHtml = (str: string) =>
  String(str || '')
    .replace(/&/g, '&amp;')
    .replace(/</g, '&lt;')
    .replace(/>/g, '&gt;')
    .replace(/"/g, '&quot;')
    .replace(/'/g, '&#39;');

export const CompanyDashboard: React.FC = () => {
  const { user, entreprise, loading, refreshProfile } = useAuth();
  const { lang } = useLanguage();
  const [activeTab, setActiveTab] = useState(() => {
    if (typeof window !== 'undefined' && window.location.hash) {
      const h = window.location.hash.replace('#', '').toLowerCase();
      if (['overview', 'company-profile', 'offers', 'applicants', 'tests', 'interviews'].includes(h)) {
        return h;
      }
    }
    return 'overview';
  });

  useEffect(() => {
    const handleHashChange = () => {
      if (typeof window !== 'undefined' && window.location.hash) {
        const h = window.location.hash.replace('#', '').toLowerCase();
        if (['overview', 'company-profile', 'offers', 'applicants', 'tests', 'interviews'].includes(h)) {
          setActiveTab(h);
        }
      }
    };
    window.addEventListener('hashchange', handleHashChange);
    return () => window.removeEventListener('hashchange', handleHashChange);
  }, []);

  const [offres, setOffres] = useState<Offre[]>([]);
  const [candidatures, setCandidatures] = useState<Candidature[]>([]);
  const [entretiens, setEntretiens] = useState<Entretien[]>([]);
  const [testsTechniques, setTestsTechniques] = useState<TestTechnique[]>([]);
  const [passagesTests, setPassagesTests] = useState<PassageTest[]>([]);
  const [stats, setStats] = useState<any>({});

  const [filterOfferId, setFilterOfferId] = useState<string>('ALL');
  const [filterAppStatus, setFilterAppStatus] = useState<string>('EN_ATTENTE');

  // --- ÉDITEUR MANUEL DE TEST TECHNIQUE (QCM) ---
  const [studioOpen, setStudioOpen] = useState(false);
  const [editingTestId, setEditingTestId] = useState<number | null>(null);
  const [studioOffre, setStudioOffre] = useState<Offre | null>(null);
  const [studioTitre, setStudioTitre] = useState('');
  const [studioDescription, setStudioDescription] = useState('');
  const [studioDuree, setStudioDuree] = useState(20);
  const [studioScoreMin, setStudioScoreMin] = useState(60);
  const [studioQuestions, setStudioQuestions] = useState<QuestionDTO[]>([]);
  const [savingStudioTest, setSavingStudioTest] = useState(false);

  // Modal Détail Réponses Candidat
  const [selectedPassageDetail, setSelectedPassageDetail] = useState<PassageDetailDTO | null>(null);
  const [loadingPassageDetail, setLoadingPassageDetail] = useState<number | null>(null);

  // Offer Form Modal
  const [showOfferModal, setShowOfferModal] = useState(false);
  const [savingOffer, setSavingOffer] = useState(false);
  const [schedulingInterview, setSchedulingInterview] = useState(false);
  const [editingOffer, setEditingOffer] = useState<Offre | null>(null);
  const [offerForm, setOfferForm] = useState({
    titre: '',
    description: '',
    missions: '',
    profilRecherche: '',
    localisation: '',
    modeTravail: 'Hybride',
    categorie: 'Ingénierie & Tech',
    typeContrat: 'CDI',
    niveauExperience: 'Confirmé (3–5 ans)',
    competencesRequises: '',
    salaire: '',
    salaireMax: '',
    dateExpiration: '',
    statut: 'ACTIVE',
    hasTest: false,
    testTechniqueId: '',
  });

  // Interview Schedule Modal
  const [scheduleTarget, setScheduleTarget] = useState<Candidature | null>(null);
  const [selectedCandidateProfile, setSelectedCandidateProfile] = useState<Candidature | null>(null);
  const [interviewForm, setInterviewForm] = useState({
    dateEntretien: '',
    typeEntretien: 'Visioconférence',
    lienOuLieu: '',
    commentaire: '',
  });

  // Company Profile state
  const [compForm, setCompForm] = useState({
    nomEntreprise: '',
    nomContact: '',
    telephone: '',
    secteur: '',
    description: '',
    adresse: '',
    siteWeb: '',
    tailleEntreprise: '',
  });
  const [uploadingLogo, setUploadingLogo] = useState(false);

  const loadCompanyData = async () => {
    try {
      const [offresRes, appsRes, intRes, statsRes, testsRes, passagesRes] = await Promise.all([
        api.get('/api/offres/me'),
        api.get('/api/candidatures/entreprise'),
        api.get('/api/entretiens/me'),
        api.get('/api/stats/entreprise'),
        api.get('/api/evaluations-tests/tests/entreprise').catch(() => ({ data: [] })),
        api.get('/api/evaluations-tests/tests/passages-entreprise').catch(() => ({ data: [] })),
      ]);
      const rawOffres = Array.isArray(offresRes.data)
        ? offresRes.data
        : Array.isArray(offresRes.data?.content)
        ? offresRes.data.content
        : [];
      setOffres(rawOffres);
      const rawApps = Array.isArray(appsRes.data)
        ? appsRes.data
        : Array.isArray(appsRes.data?.content)
        ? appsRes.data.content
        : [];
      setCandidatures(rawApps);
      const rawInts = Array.isArray(intRes.data)
        ? intRes.data
        : Array.isArray(intRes.data?.content)
        ? intRes.data.content
        : [];
      setEntretiens(rawInts);
      setStats(statsRes.data || {});
      setTestsTechniques(Array.isArray(testsRes.data) ? testsRes.data : []);
      setPassagesTests(Array.isArray(passagesRes.data) ? passagesRes.data : []);
    } catch {
      // handled gracefully
    }
  };

  const createEmptyQuestion = (): QuestionDTO => ({
    id: Date.now() + Math.floor(Math.random() * 1000),
    question: '',
    options: ['', '', '', ''],
    bonneReponse: 0,
    explication: '',
  });

  const openTestStudio = (test?: TestTechnique, offre?: Offre) => {
    const selectedOffre = offre || (test && test.offreId ? offres.find((o) => o.id === test.offreId) : null) || null;
    setStudioOffre(selectedOffre);

    if (test) {
      setEditingTestId(test.id);
      setStudioTitre(test.titre);
      setStudioDescription(test.description || '');
      setStudioDuree(test.dureeMinutes || 20);
      setStudioScoreMin(test.scoreMinimum || 60);
      setStudioQuestions(
        test.questions && test.questions.length > 0
          ? JSON.parse(JSON.stringify(test.questions))
          : [createEmptyQuestion()]
      );
    } else {
      setEditingTestId(null);
      setStudioTitre(selectedOffre ? `Test Technique - ${selectedOffre.titre}` : '');
      setStudioDescription('');
      setStudioDuree(20);
      setStudioScoreMin(60);
      setStudioQuestions([createEmptyQuestion()]);
    }
    setStudioOpen(true);
  };

  const handleUpdateQuestion = (index: number, updated: Partial<QuestionDTO>) => {
    setStudioQuestions((prev) =>
      prev.map((q, i) => (i === index ? { ...q, ...updated } : q))
    );
  };

  const handleUpdateOption = (qIndex: number, optIndex: number, val: string) => {
    setStudioQuestions((prev) =>
      prev.map((q, i) => {
        if (i !== qIndex) return q;
        const newOpts = [...q.options];
        newOpts[optIndex] = val;
        return { ...q, options: newOpts };
      })
    );
  };

  const handleDeleteQuestion = (index: number) => {
    setStudioQuestions((prev) => prev.filter((_, i) => i !== index));
  };

  const handleAddManualQuestion = () => {
    setStudioQuestions((prev) => [...prev, createEmptyQuestion()]);
  };

  const handleSaveStudioTest = async (publier: boolean) => {
    const finalTitre = studioTitre.trim();
    if (!finalTitre) {
      toast.warning('Veuillez saisir un titre pour le test technique.');
      return;
    }
    if (studioQuestions.length === 0) {
      toast.warning('Ajoutez au moins une question QCM avant d’enregistrer.');
      return;
    }
    if (studioDuree < 1 || studioDuree > 240) {
      toast.warning('La durée du test doit être comprise entre 1 et 240 minutes.');
      return;
    }
    if (studioScoreMin < 0 || studioScoreMin > 100) {
      toast.warning('Le score minimum doit être compris entre 0 et 100%.');
      return;
    }

    // Validate every question and trim empty trailing options while preserving correct answer index
    const cleanedQuestions: QuestionDTO[] = [];
    for (let i = 0; i < studioQuestions.length; i++) {
      const q = studioQuestions[i];
      if (!q.question || !q.question.trim()) {
        toast.warning(`La question #${i + 1} est vide.`);
        return;
      }
      const trimmedOpts = q.options.map((o) => o.trim());
      const nonEmptyIndices = trimmedOpts
        .map((val, idx) => (val ? idx : -1))
        .filter((idx) => idx !== -1);
      if (nonEmptyIndices.length < 2) {
        toast.warning(`La question #${i + 1} doit avoir au moins 2 choix renseignés.`);
        return;
      }
      if (!trimmedOpts[q.bonneReponse]) {
        toast.warning(`La bonne réponse sélectionnée pour la question #${i + 1} est vide.`);
        return;
      }
      const newCorrectIdx = nonEmptyIndices.indexOf(q.bonneReponse);
      cleanedQuestions.push({
        id: i + 1,
        question: q.question.trim(),
        options: nonEmptyIndices.map((idx) => trimmedOpts[idx]),
        bonneReponse: newCorrectIdx,
        explication: q.explication ? q.explication.trim() : '',
      });
    }

    setSavingStudioTest(true);
    try {
      const payload = {
        offreId: studioOffre ? studioOffre.id : null,
        titre: finalTitre,
        description: studioDescription.trim(),
        dureeMinutes: Number(studioDuree),
        scoreMinimum: Number(studioScoreMin),
        questions: cleanedQuestions,
        questionsCustom: cleanedQuestions,
        publie: publier,
        statut: publier ? 'PUBLIE' : 'BROUILLON',
      };

      let savedTest: TestTechnique | null = null;
      if (editingTestId) {
        const res = await api.put(`/api/evaluations-tests/tests/${editingTestId}`, payload);
        savedTest = res.data;
      } else {
        const res = await api.post('/api/evaluations-tests/tests', payload);
        savedTest = res.data;
      }

      setStudioOpen(false);
      await loadCompanyData();

      // If the Offer Modal is currently open with "Avec test", automatically select this newly published test!
      if (showOfferModal && publier && savedTest?.id) {
        setOfferForm((prev) => ({
          ...prev,
          hasTest: true,
          testTechniqueId: String(savedTest!.id),
        }));
      }

      await showProfessionalSuccessModal(
        publier ? 'Test Technique Publié !' : 'Brouillon Enregistré',
        publier
          ? `Le test « ${payload.titre} » (${cleanedQuestions.length} question(s)) est prêt et peut être sélectionné lors de la publication d'une offre.`
          : `Le test « ${payload.titre} » a été enregistré en brouillon.`
      );
    } catch (err: any) {
      toast.error(err, 'Enregistrement du test');
    } finally {
      setSavingStudioTest(false);
    }
  };

  const handleQuickPublishTest = async (testId: number) => {
    try {
      await api.patch(`/api/evaluations-tests/tests/${testId}/publier`);
      toast.success('Test technique publié avec succès !');
      await loadCompanyData();
    } catch (err: any) {
      toast.error(err, 'Publication du test');
    }
  };

  const handleDeleteTest = async (testId: number) => {
    const ok = await confirmProfessionalAction(
      'Supprimer ce test technique ?',
      'Cette action est irréversible. Un test déjà passé par des candidats ne peut pas être supprimé.',
      'Supprimer'
    );
    if (!ok) return;
    try {
      await api.delete(`/api/evaluations-tests/tests/${testId}`);
      toast.success('Test technique supprimé.');
      await loadCompanyData();
    } catch (err: any) {
      toast.error(err, 'Suppression du test');
    }
  };

  const handleViewPassageDetail = async (passageId: number) => {
    setLoadingPassageDetail(passageId);
    try {
      const res = await api.get<PassageDetailDTO>(`/api/evaluations-tests/passages/${passageId}/details`);
      setSelectedPassageDetail(res.data);
    } catch (err: any) {
      toast.error('Impossible de récupérer les détails des réponses.');
    } finally {
      setLoadingPassageDetail(null);
    }
  };

  useEffect(() => {
    if (loading) return;
    if (user?.role !== 'ENTREPRISE') return;
    loadCompanyData();
  }, [loading, user?.id, user?.role]);

  useEffect(() => {
    if (entreprise) {
      setCompForm({
        nomEntreprise: entreprise.nomEntreprise || '',
        nomContact: entreprise.nomContact || '',
        telephone: entreprise.telephone || '',
        secteur: entreprise.secteur || '',
        description: entreprise.description || '',
        adresse: entreprise.adresse || '',
        siteWeb: entreprise.siteWeb || '',
        tailleEntreprise: entreprise.tailleEntreprise || '',
      });
    }
  }, [entreprise]);

  const openNewOfferModal = () => {
    setEditingOffer(null);
    setOfferForm({
      titre: '',
      description: '',
      missions: '',
      profilRecherche: '',
      localisation: entreprise?.adresse || '',
      modeTravail: 'Hybride',
      categorie: 'Ingénierie & Tech',
      typeContrat: 'CDI',
      niveauExperience: 'Confirmé (3–5 ans)',
      competencesRequises: '',
      salaire: '',
      salaireMax: '',
      dateExpiration: '',
      statut: 'ACTIVE',
      hasTest: false,
      testTechniqueId: '',
    });
    setShowOfferModal(true);
  };

  const openEditOfferModal = (o: Offre) => {
    setEditingOffer(o);
    setOfferForm({
      titre: o.titre,
      description: o.description,
      missions: o.missions || '',
      profilRecherche: o.profilRecherche || '',
      localisation: o.localisation,
      modeTravail: o.modeTravail || 'Hybride',
      categorie: o.categorie || 'Ingénierie & Tech',
      typeContrat: o.typeContrat,
      niveauExperience: o.niveauExperience || 'Confirmé (3–5 ans)',
      competencesRequises: o.competencesRequises || '',
      salaire: o.salaire ? String(o.salaire) : '',
      salaireMax: o.salaireMax ? String(o.salaireMax) : '',
      dateExpiration: o.dateExpiration ? String(o.dateExpiration).slice(0, 10) : '',
      statut: o.statut,
      hasTest: !!o.testTechniqueId,
      testTechniqueId: o.testTechniqueId ? String(o.testTechniqueId) : '',
    });
    setShowOfferModal(true);
  };

  const handleSaveOffer = async (e: React.FormEvent) => {
    e.preventDefault();
    if (savingOffer) return;
    setSavingOffer(true);
    try {
      // CONTRÔLE ANTI-DOUBLON : Une entreprise ne peut pas avoir deux offres actives/brouillon avec le même titre (création ou modification)
      const titreNormalise = offerForm.titre.trim().replace(/\s+/g, ' ').toLowerCase();
      if (titreNormalise.length < 3) {
        toast.warning('Le titre du poste doit contenir au moins 3 caractères.');
        return;
      }
      const duplicateOffer = offres.find(
        (o) =>
          (!editingOffer || o.id !== editingOffer.id) &&
          o.titre &&
          o.titre.trim().replace(/\s+/g, ' ').toLowerCase() === titreNormalise &&
          (o.statut === 'ACTIVE' || o.statut === 'BROUILLON')
      );
      if (duplicateOffer) {
        await Swal.fire({
          icon: 'warning',
          title: 'Offre d’emploi en doublon !',
          html: `
            <p>Une offre intitulée <strong>« ${escapeHtml(offerForm.titre.trim())} »</strong> existe déjà pour votre entreprise (Statut : ${escapeHtml(duplicateOffer.statut)}).</p>
            <p style="color: #64748b; font-size: 13px; margin-top: 8px;">
              Il est interdit de publier deux fois la même offre. Modifiez l’offre existante ou choisissez un intitulé distinct.
            </p>
          `,
          confirmButtonText: 'Compris',
          confirmButtonColor: '#1967d2',
        });
        return;
      }

      const salMin = offerForm.salaire !== '' ? Number(offerForm.salaire) : null;
      const salMax = offerForm.salaireMax !== '' ? Number(offerForm.salaireMax) : null;
      if ((salMin !== null && salMin < 0) || (salMax !== null && salMax < 0)) {
        toast.error('Les salaires ne peuvent pas être négatifs.');
        return;
      }
      if (salMin !== null && salMax !== null && salMax < salMin) {
        toast.error('Le salaire maximum doit être supérieur ou égal au salaire minimum.');
        return;
      }

      if (offerForm.hasTest && !offerForm.testTechniqueId) {
        toast.warning('Veuillez d’abord créer et sélectionner un test technique publié, ou choisir « Sans test technique ».');
        return;
      }

      const { hasTest, testTechniqueId, dateExpiration, ...restOffer } = offerForm;
      const payload = {
        ...restOffer,
        titre: offerForm.titre.trim(),
        salaire: salMin,
        salaireMax: salMax,
        dateExpiration: dateExpiration ? dateExpiration : null,
        testTechniqueId: hasTest && testTechniqueId ? Number(testTechniqueId) : null,
      };
      if (editingOffer) {
        await api.put(`/api/offres/${editingOffer.id}`, payload);
        await showProfessionalSuccessModal(
          'Offre mise à jour',
          `L’offre « ${offerForm.titre} » a été enregistrée avec succès.`
        );
      } else {
        await api.post('/api/offres', payload);
        await showProfessionalSuccessModal(
          'Nouvelle offre publiée !',
          `L’offre « ${offerForm.titre} » est désormais visible par les candidats.`
        );
      }
      setShowOfferModal(false);
      await loadCompanyData();
    } catch (err: any) {
      toast.error(err, 'Enregistrement de l’offre');
    } finally {
      setSavingOffer(false);
    }
  };

  const handleDeleteOffer = async (id: number) => {
    const targetOffer = offres.find((o) => o.id === id);
    const applicantsCount =
      targetOffer?.nombreCandidatures ||
      candidatures.filter((c) => c.offreId === id).length;

    const confirmed = await confirmProfessionalAction(
      `Supprimer l’offre « ${targetOffer?.titre || 'cette offre'} » ?`,
      applicantsCount > 0
        ? `Attention : ${applicantsCount} candidature(s) sont rattachée(s) à cette offre. La suppression retirera l'offre de la plateforme pour tous les candidats.`
        : 'Cette action supprimera définitivement cette offre d’emploi de la plateforme.',
      'Oui, supprimer définitivement',
      'Annuler'
    );
    if (!confirmed) return;
    try {
      await api.delete(`/api/offres/${id}`);
      setOffres((prev) => prev.filter((o) => o.id !== id));
      toast.success('Offre d’emploi supprimée avec succès.');
      await loadCompanyData();
    } catch (err) {
      toast.error(err, 'Suppression impossible');
    }
  };

  const handleUpdateCandidatureStatus = async (
    candidatureId: number,
    statut: StatutCandidature,
    note?: string
  ) => {
    try {
      await api.patch(`/api/candidatures/${candidatureId}/statut`, {
        statut,
        noteRecruteur: note,
      });
      toast.success(
        statut === 'ACCEPTEE'
          ? 'Candidature acceptée ! Elle a été retirée de la liste en attente.'
          : statut === 'REFUSEE'
          ? 'Candidature refusée.'
          : `Statut de la candidature mis à jour (${statut})`
      );
      setCandidatures((prev) =>
        prev.map((c) => (c.id === candidatureId ? { ...c, statut, noteRecruteur: note || c.noteRecruteur } : c))
      );
      await loadCompanyData();
    } catch (err: any) {
      toast.error(err?.response?.data?.message || err?.message || 'Impossible de mettre à jour le statut.');
      // Auto-refresh so stale buttons (e.g. candidate just withdrew RETIREE) disappear immediately
      await loadCompanyData();
    }
  };

  const handleScheduleInterview = async (e: React.FormEvent) => {
    e.preventDefault();
    if (!scheduleTarget || schedulingInterview) return;
    setSchedulingInterview(true);
    try {
      const formattedDate =
        interviewForm.dateEntretien.length === 16
          ? `${interviewForm.dateEntretien}:00`
          : interviewForm.dateEntretien;

      if (!formattedDate || new Date(formattedDate).getTime() <= Date.now()) {
        toast.error('La date et l’heure de l’entretien doivent être dans le futur.');
        return;
      }

      const mode = getInterviewMode(interviewForm.typeEntretien);
      const cleanLocation = interviewForm.lienOuLieu.trim();
      if (!cleanLocation) {
        toast.warning(
          mode === 'video'
            ? 'Veuillez coller un lien de visioconférence ou cliquer sur « Générer un lien vidéo gratuit ».'
            : mode === 'onsite'
            ? 'Veuillez saisir l’adresse du lieu de l’entretien.'
            : 'Veuillez saisir le numéro de téléphone pour l’entretien.'
        );
        return;
      }
      if (mode === 'video' && !isHttpUrl(cleanLocation)) {
        toast.warning('Le lien de visioconférence doit commencer par https:// (ex: Google Meet, Zoom, Teams ou lien généré).');
        return;
      }

      await api.post('/api/entretiens', {
        candidatureId: scheduleTarget.id,
        dateEntretien: formattedDate,
        typeEntretien: interviewForm.typeEntretien,
        lienOuLieu: cleanLocation,
        commentaire: interviewForm.commentaire.trim(),
      });

      const targetName = scheduleTarget.candidatNom;
      const targetOffer = scheduleTarget.offreTitre;
      setScheduleTarget(null);
      setInterviewForm({
        dateEntretien: '',
        typeEntretien: 'Visioconférence',
        lienOuLieu: '',
        commentaire: '',
      });
      await loadCompanyData();

      await Swal.fire({
        icon: 'success',
        title: 'Entretien planifié & Invitation envoyée !',
        html: `
          <div style="text-align: left; font-size: 14px; line-height: 1.6;">
            <p>L’entretien a été planifié avec <strong>${escapeHtml(targetName)}</strong> pour le poste de <strong>${escapeHtml(targetOffer)}</strong>.</p>
            <div style="background: #f1f5f9; padding: 14px; border-radius: 10px; margin: 12px 0; border: 1px solid #e2e8f0;">
              <div>📅 <strong>Date :</strong> ${escapeHtml(new Date(formattedDate).toLocaleString('fr-FR', { dateStyle: 'full', timeStyle: 'short' }))}</div>
              <div style="margin-top: 6px;">📍 <strong>${escapeHtml(interviewForm.typeEntretien)} :</strong> ${
                isHttpUrl(cleanLocation)
                  ? `<a href="${escapeHtml(cleanLocation)}" target="_blank" rel="noopener noreferrer" style="color:#1967d2; font-weight: 600; word-break: break-all;">${escapeHtml(cleanLocation)}</a>`
                  : escapeHtml(cleanLocation)
              }</div>
            </div>
            <p style="color: #059669; font-weight: 600; margin: 0;">
              ✓ Le candidat a été notifié par e-mail et dans son espace personnel.
            </p>
          </div>
        `,
        confirmButtonText: 'Fermer',
        confirmButtonColor: '#1967d2',
      });
    } catch (err: any) {
      toast.error(err?.response?.data?.message || err?.message || 'Erreur lors de la planification de l’entretien.');
      await loadCompanyData();
    } finally {
      setSchedulingInterview(false);
    }
  };

  const handleUpdateInterviewStatus = async (id: number, statut: string) => {
    try {
      await api.patch(`/api/entretiens/${id}`, { statut });
      toast.success('Statut de l’entretien mis à jour.');
      await loadCompanyData();
    } catch (err: any) {
      toast.error(err?.message || 'Erreur lors de la modification.');
    }
  };

  // Reprogrammer ou modifier le lien/lieu d'un entretien et notifier le candidat par e-mail
  const handleEditInterviewMeetingLink = async (ent: Entretien) => {
    const mode = getInterviewMode(ent.typeEntretien);
    const currentDateVal = ent.dateEntretien ? String(ent.dateEntretien).slice(0, 16) : '';
    const minDateVal = new Date(Date.now() + 5 * 60000).toISOString().slice(0, 16);
    const linkLabel =
      mode === 'video' ? 'Lien de visioconférence' : mode === 'onsite' ? 'Adresse du rendez-vous' : 'Numéro de téléphone';
    const linkPlaceholder =
      mode === 'video'
        ? 'https://meet.ffmuc.net/... ou https://meet.google.com/...'
        : mode === 'onsite'
        ? 'Adresse complète du bureau'
        : '+216 ...';

    const { value: formValues, isConfirmed } = await Swal.fire({
      title: 'Modifier / Reprogrammer l’entretien',
      html: `
        <div style="text-align:left;display:flex;flex-direction:column;gap:12px;">
          <p style="margin:0;font-size:13px;color:#64748b;">Candidat : <strong>${escapeHtml(ent.candidatNom)}</strong></p>
          <div>
            <label style="display:block;font-size:12px;font-weight:700;margin-bottom:4px;color:#334155;">Date & heure de l'entretien *</label>
            <input id="swal-ent-date" type="datetime-local" class="swal2-input" style="margin:0;width:100%;" value="${escapeHtml(currentDateVal)}" min="${escapeHtml(minDateVal)}" />
          </div>
          <div>
            <label style="display:block;font-size:12px;font-weight:700;margin-bottom:4px;color:#334155;">${escapeHtml(linkLabel)} *</label>
            <input id="swal-ent-link" type="${mode === 'video' ? 'url' : 'text'}" class="swal2-input" style="margin:0;width:100%;" value="${escapeHtml(ent.lienOuLieu || '')}" placeholder="${escapeHtml(linkPlaceholder)}" />
          </div>
        </div>
      `,
      showCancelButton: true,
      confirmButtonText: 'Enregistrer & Notifier',
      cancelButtonText: 'Annuler',
      confirmButtonColor: '#1967d2',
      preConfirm: () => {
        const dateEl = document.getElementById('swal-ent-date') as HTMLInputElement | null;
        const linkEl = document.getElementById('swal-ent-link') as HTMLInputElement | null;
        const dateVal = dateEl?.value?.trim() || '';
        const linkVal = linkEl?.value?.trim() || '';
        if (!dateVal) {
          Swal.showValidationMessage('Veuillez choisir une date et une heure.');
          return false;
        }
        if (new Date(dateVal) <= new Date()) {
          Swal.showValidationMessage('La nouvelle date doit être dans le futur.');
          return false;
        }
        if (!linkVal) {
          Swal.showValidationMessage(`Le champ « ${linkLabel} » est obligatoire.`);
          return false;
        }
        return { dateEntretien: dateVal, lienOuLieu: linkVal };
      },
    });

    if (!isConfirmed || !formValues) return;

    try {
      await api.patch(`/api/entretiens/${ent.id}`, {
        dateEntretien: formValues.dateEntretien,
        lienOuLieu: formValues.lienOuLieu,
      });
      toast.success('Entretien mis à jour ! Le candidat a été notifié par e-mail.');
      await loadCompanyData();
    } catch (err: any) {
      toast.error(err?.response?.data?.message || err?.message || 'Erreur lors de la mise à jour.');
    }
  };

  const handleSaveCompanyProfile = async (e: React.FormEvent) => {
    e.preventDefault();
    try {
      await api.put('/api/entreprises/me', {
        ...compForm,
        logoUrl: entreprise?.logoUrl,
      });
      await refreshProfile();
      toast.success('Profil entreprise mis à jour !');
    } catch {
      toast.error('Erreur lors de la sauvegarde.');
    }
  };

  const handleLogoUpload = async (e: React.ChangeEvent<HTMLInputElement>) => {
    const file = e.target.files?.[0];
    if (!file) return;
    setUploadingLogo(true);
    try {
      const res = await uploadDocumentOrLogo(file, 'logo');
      await refreshProfile();
      toast.success(`Logo "${res.fileName}" téléchargé avec succès !`);
    } catch (err: any) {
      toast.error(err.message || 'Erreur lors du téléchargement du logo.');
    } finally {
      setUploadingLogo(false);
    }
  };

  const handleSelectPresetLogo = async (logoUrl: string) => {
    try {
      await api.put('/api/entreprises/me', {
        ...compForm,
        logoUrl,
      });
      await refreshProfile();
      toast.success('Logo d’entreprise mis à jour en 1 clic !');
    } catch (err) {
      toast.error(err, 'Mise à jour du logo');
    }
  };

  const activeCandidatures = candidatures.filter((c) => c.statut !== 'RETIREE');
  const activeEntretiens = entretiens.filter((e) => e.statut !== 'ANNULE');

  const tabs = [
    {
      id: 'overview',
      label: lang === 'ar' ? 'لوحة التحكم' : 'Tableau de bord',
      laIcon: 'la la-home',
    },
    {
      id: 'company-profile',
      label: lang === 'ar' ? 'ملف الشركة' : 'Profil de l’entreprise',
      laIcon: 'la la-user-tie',
    },
    {
      id: 'offers',
      label: lang === 'ar' ? 'إدارة عروضي' : 'Gérer mes offres',
      laIcon: 'la la-briefcase',
      badge: offres.length,
    },
    {
      id: 'applicants',
      label: lang === 'ar' ? 'الترشيحات' : 'Candidatures reçues',
      laIcon: 'la la-file-invoice',
      badge: activeCandidatures.length,
    },
    {
      id: 'tests',
      label: lang === 'ar' ? 'الاختبارات التقنية' : 'Tests Techniques QCM',
      laIcon: 'la la-laptop-code',
      badge: testsTechniques.length,
    },
    {
      id: 'interviews',
      label: lang === 'ar' ? 'مواعيد المقابلات' : 'Entretiens planifiés',
      laIcon: 'la la-calendar-check',
      badge: entretiens.filter((e) => e.statut === 'PLANIFIE').length,
    },
  ];

  const filteredCandidatures = candidatures.filter((c) => {
    if (filterOfferId !== 'ALL' && String(c.offreId) !== filterOfferId) return false;
    if (filterAppStatus === 'EN_ATTENTE') {
      return c.statut === 'EN_ATTENTE' || c.statut === 'EN_COURS_EXAMEN';
    }
    if (filterAppStatus !== 'ALL' && c.statut !== filterAppStatus) return false;
    return true;
  });

  if (!loading && user?.role !== 'ENTREPRISE') {
    return <Navigate to="/auth" replace />;
  }

  if (loading || !user) {
    return (
      <DashboardLayout
        title={lang === 'ar' ? 'جارٍ التحميل...' : 'Chargement...'}
        subtitle={lang === 'ar' ? 'إعداد مساحة الشركة' : 'Préparation de votre espace entreprise'}
        roleLabel={lang === 'ar' ? 'شركة' : 'ENTREPRISE'}
        tabs={tabs}
        activeTab={activeTab}
        onTabChange={setActiveTab}
      >
        <div style={{ padding: '80px 20px', textAlign: 'center' }}>
          <div className="spinner-border text-primary" role="status"></div>
          <p style={{ marginTop: '15px', color: '#64748b' }}>
            {lang === 'ar' ? 'جارٍ تحميل بيانات الشركة...' : 'Chargement de votre espace entreprise...'}
          </p>
        </div>
      </DashboardLayout>
    );
  }

  return (
    <DashboardLayout
      title={entreprise?.nomEntreprise || (lang === 'ar' ? 'فضاء مسؤولي التوظيف' : 'Espace Recruteur')}
      subtitle={entreprise?.secteur || (lang === 'ar' ? 'إدارة عروض العمل، طلبات الترشيح ومواعيد المقابلات' : 'Gérez vos offres d’emploi, candidatures et entretiens')}
      roleLabel={lang === 'ar' ? 'شركة' : 'ENTREPRISE'}
      tabs={tabs}
      activeTab={activeTab}
      onTabChange={setActiveTab}
      actions={
        <button
          onClick={openNewOfferModal}
          className="theme-btn btn-style-one"
          style={{ border: 'none', cursor: 'pointer' }}
        >
          <i className="la la-plus" style={{ marginRight: '6px' }}></i>
          {lang === 'ar' ? 'نشر عرض عمل جديد' : 'Publier une nouvelle offre'}
        </button>
      }
    >
      {activeTab === 'overview' && (
        <>
          <div className="row">
            <KpiCard
              label={lang === 'ar' ? 'عروض العمل المنشورة' : 'Offres publiées'}
              value={offres.length}
              laIcon="la la-briefcase"
              accent="blue"
            />
            <KpiCard
              label={lang === 'ar' ? 'طلبات التوظيف الواردة' : 'Candidatures reçues'}
              value={activeCandidatures.length}
              laIcon="la la-file-invoice"
              accent="red"
            />
            <KpiCard
              label={lang === 'ar' ? 'قيد المراجعة' : "En attente d'examen"}
              value={activeCandidatures.filter((c) => c.statut === 'EN_ATTENTE' || c.statut === 'EN_COURS_EXAMEN').length}
              laIcon="la la-clock"
              accent="yellow"
            />
            <KpiCard
              label={lang === 'ar' ? 'المقابلات المحددة' : 'Entretiens programmés'}
              value={entretiens.filter((e) => e.statut === 'PLANIFIE').length}
              laIcon="la la-calendar-check"
              accent="green"
            />
          </div>

          <div className="row">
            <div className="col-xl-7 col-lg-12">
              <div className="graph-widget ls-widget" style={{ borderRadius: '16px' }}>
                <div className="widget-title" style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center' }}>
                  <h4>📊 Performance des offres (Candidatures par poste)</h4>
                  <span style={{ fontSize: '12px', color: '#64748b' }}>Temps réel</span>
                </div>
                <div className="widget-content" style={{ minHeight: '260px', padding: '24px' }}>
                  {offres.length === 0 ? (
                    <div style={{ display: 'flex', alignItems: 'center', justifyContent: 'center', height: '200px', color: '#94a3b8' }}>
                      Aucune offre d'emploi active pour le moment.
                    </div>
                  ) : (
                    <div style={{ display: 'flex', alignItems: 'flex-end', justifyContent: 'space-around', height: '220px', gap: '15px', paddingTop: '10px' }}>
                      {offres.slice(0, 6).map((o, idx: number) => {
                        const count = o.nombreCandidatures ?? activeCandidatures.filter((c) => c.offreId === o.id).length;
                        const maxVal = Math.max(...offres.map((item) => item.nombreCandidatures ?? activeCandidatures.filter((c) => c.offreId === item.id).length), 1);
                        const pct = count === 0 ? 6 : Math.max((count / maxVal) * 100, 15);
                        return (
                          <div key={idx} style={{ flex: 1, display: 'flex', flexDirection: 'column', alignItems: 'center', height: '100%', justifyContent: 'flex-end' }}>
                            <span style={{ fontSize: '13px', fontWeight: 800, color: '#1967d2', marginBottom: '6px' }}>{count}</span>
                            <div
                              style={{
                                width: '100%',
                                maxWidth: '44px',
                                height: `${pct}%`,
                                background: 'linear-gradient(180deg, #3b82f6 0%, #1d4ed8 100%)',
                                borderRadius: '8px 8px 0 0',
                                transition: 'height 0.4s ease',
                                boxShadow: '0 4px 6px -1px rgba(59, 130, 246, 0.3)',
                              }}
                            ></div>
                            <span
                              style={{
                                fontSize: '11px',
                                fontWeight: 600,
                                color: '#475569',
                                marginTop: '10px',
                                textAlign: 'center',
                                whiteSpace: 'nowrap',
                                overflow: 'hidden',
                                textOverflow: 'ellipsis',
                                maxWidth: '95px',
                              }}
                              title={o.titre}
                            >
                              {o.titre}
                            </span>
                          </div>
                        );
                      })}
                    </div>
                  )}
                </div>
              </div>

              {/* Pipeline entonnoir de recrutement */}
              <div className="ls-widget" style={{ borderRadius: '16px', marginTop: '20px' }}>
                <div className="widget-title">
                  <h4>🎯 Entonnoir et Pipeline de Recrutement</h4>
                </div>
                <div className="widget-content" style={{ padding: '20px 24px' }}>
                  <div style={{ display: 'flex', flexDirection: 'column', gap: '14px' }}>
                    {[
                      { label: 'Candidatures Reçues', count: activeCandidatures.length, color: '#3b82f6', pct: activeCandidatures.length ? 100 : 0 },
                      {
                        label: 'En Cours d’Examen',
                        count: activeCandidatures.filter((c) => c.statut === 'EN_COURS_EXAMEN' || c.statut === 'EN_ATTENTE').length,
                        color: '#f59e0b',
                        pct: activeCandidatures.length ? Math.round((activeCandidatures.filter((c) => c.statut === 'EN_COURS_EXAMEN' || c.statut === 'EN_ATTENTE').length / activeCandidatures.length) * 100) : 0,
                      },
                      {
                        label: 'Sélectionnés en Entretien',
                        count: activeEntretiens.length,
                        color: '#8b5cf6',
                        pct: activeCandidatures.length ? Math.round((activeEntretiens.length / activeCandidatures.length) * 100) : 0,
                      },
                      {
                        label: 'Candidats Retenus (Acceptés)',
                        count: activeCandidatures.filter((c) => c.statut === 'ACCEPTEE').length,
                        color: '#10b981',
                        pct: activeCandidatures.length ? Math.round((activeCandidatures.filter((c) => c.statut === 'ACCEPTEE').length / activeCandidatures.length) * 100) : 0,
                      },
                    ].map((step, sIdx) => (
                      <div key={sIdx}>
                        <div style={{ display: 'flex', justifyContent: 'space-between', fontSize: '13px', fontWeight: 600, marginBottom: '6px' }}>
                          <span style={{ color: '#1e293b' }}>{step.label}</span>
                          <span style={{ color: step.color, fontWeight: 700 }}>
                            {step.count} candidat(s) ({step.pct}%)
                          </span>
                        </div>
                        <div style={{ height: '8px', background: '#f1f5f9', borderRadius: '4px', overflow: 'hidden' }}>
                          <div
                            style={{
                              height: '100%',
                              width: `${Math.max(step.pct, step.count > 0 ? 8 : 0)}%`,
                              background: step.color,
                              borderRadius: '4px',
                              transition: 'width 0.5s ease',
                            }}
                          ></div>
                        </div>
                      </div>
                    ))}
                  </div>
                </div>
              </div>
            </div>

            <div className="col-xl-5 col-lg-12">
              <div className="notification-widget ls-widget">
                <div className="widget-title">
                  <h4>Dernières candidatures reçues</h4>
                  <button
                    onClick={() => setActiveTab('applicants')}
                    style={{
                      background: 'none',
                      border: 'none',
                      color: '#1967d2',
                      fontWeight: 600,
                      cursor: 'pointer',
                    }}
                  >
                    Tout voir →
                  </button>
                </div>
                <div className="widget-content">
                  <ul className="notification-list">
                    {candidatures.slice(0, 5).map((c) => (
                      <li key={c.id}>
                        <span className="icon la la-briefcase"></span>{' '}
                        <strong>{c.candidatNom}</strong> a postulé à{' '}
                        <span className="colored">{c.offreTitre}</span>
                        <div style={{ marginTop: '5px' }}>
                          <StatusBadge status={c.statut} />
                        </div>
                      </li>
                    ))}
                  </ul>
                </div>
              </div>
            </div>
          </div>
        </>
      )}

      {activeTab === 'offers' && (
        <div className="row">
          <div className="col-lg-12">
            <div className="ls-widget">
              <div className="tabs-box">
                <div className="widget-title">
                  <h4>Gestion de nos offres d’emploi ({offres.length})</h4>
                  <div className="chosen-outer">
                    <button
                      onClick={openNewOfferModal}
                      className="theme-btn btn-style-one"
                      style={{ padding: '10px 20px', border: 'none', cursor: 'pointer' }}
                    >
                      + Publier une offre
                    </button>
                  </div>
                </div>

                <div className="widget-content">
                  <div className="table-outer">
                    <table className="default-table manage-job-table">
                      <thead>
                        <tr>
                          <th>Titre du poste & Localisation</th>
                          <th>Candidatures</th>
                          <th>Contrat & Salaire</th>
                          <th>Statut</th>
                          <th>Actions</th>
                        </tr>
                      </thead>
                      <tbody>
                        {offres.map((o) => (
                          <tr key={o.id}>
                            <td>
                              <h6>{o.titre}</h6>
                              <span className="info">
                                <i className="icon la la-map-marker"></i> {o.localisation} (
                                {o.modeTravail || 'Hybride'}) · {o.categorie || 'Tech'}
                              </span>
                              {o.testTechniqueTitre && (
                                <div style={{ marginTop: '4px' }}>
                                  <span style={{ fontSize: '11px', fontWeight: 700, color: '#4f46e5', background: '#eef2ff', padding: '2px 8px', borderRadius: '10px' }}>
                                    📝 Test QCM : {o.testTechniqueTitre}
                                  </span>
                                </div>
                              )}
                            </td>
                            <td className="applied">
                              <a
                                href="#applicants"
                                onClick={(e) => {
                                  e.preventDefault();
                                  setFilterOfferId(String(o.id));
                                  setFilterAppStatus('ALL');
                                  setActiveTab('applicants');
                                }}
                              >
                                {o.nombreCandidatures || 0} candidature(s)
                              </a>
                            </td>
                            <td>
                              {o.typeContrat} <br />
                              <small>{formatSalaryRange(o.salaire, o.salaireMax)}</small>
                            </td>
                            <td>
                              <StatusBadge status={o.statut} />
                            </td>
                            <td>
                              <div className="option-box">
                                <ul className="option-list">
                                  <li>
                                    <button
                                      onClick={() => openEditOfferModal(o)}
                                      data-text="Modifier l'offre"
                                      title="Modifier l'offre"
                                    >
                                      <span className="la la-pencil"></span>
                                    </button>
                                  </li>
                                  <li>
                                    <button
                                      onClick={() => handleDeleteOffer(o.id)}
                                      data-text="Supprimer l'offre"
                                      title="Supprimer l'offre"
                                    >
                                      <span className="la la-trash"></span>
                                    </button>
                                  </li>
                                </ul>
                              </div>
                            </td>
                          </tr>
                        ))}
                      </tbody>
                    </table>
                  </div>
                </div>
              </div>
            </div>
          </div>
        </div>
      )}

      {activeTab === 'applicants' && (
        <div className="row">
          <div className="col-lg-12">
            <div className="ls-widget">
              <div className="tabs-box">
                <div className="widget-title">
                  <h4>Candidatures reçues & Consultation des CV PDF ({filteredCandidatures.length})</h4>
                  <div className="chosen-outer" style={{ display: 'flex', gap: '10px', flexWrap: 'wrap' }}>
                    <select
                      value={filterOfferId}
                      onChange={(e) => setFilterOfferId(e.target.value)}
                      className="chosen-select"
                      style={{
                        height: '42px',
                        padding: '0 14px',
                        background: '#f0f5f7',
                        borderRadius: '8px',
                        border: '1px solid #ecedf2',
                      }}
                    >
                      <option value="ALL">Toutes nos offres</option>
                      {offres.map((o) => (
                        <option key={o.id} value={String(o.id)}>
                          {o.titre}
                        </option>
                      ))}
                    </select>

                    <select
                      value={filterAppStatus}
                      onChange={(e) => setFilterAppStatus(e.target.value)}
                      className="chosen-select"
                      style={{
                        height: '42px',
                        padding: '0 14px',
                        background: '#f0f5f7',
                        borderRadius: '8px',
                        border: '1px solid #ecedf2',
                      }}
                    >
                      <option value="EN_ATTENTE">En attente de décision ({candidatures.filter((c) => c.statut === 'EN_ATTENTE' || c.statut === 'EN_COURS_EXAMEN').length})</option>
                      <option value="ENTRETIEN">Entretien planifié ({candidatures.filter((c) => c.statut === 'ENTRETIEN').length})</option>
                      <option value="ACCEPTEE">Candidatures acceptées ({candidatures.filter((c) => c.statut === 'ACCEPTEE').length})</option>
                      <option value="REFUSEE">Candidatures refusées ({candidatures.filter((c) => c.statut === 'REFUSEE').length})</option>
                      <option value="RETIREE">Retirées par le candidat ({candidatures.filter((c) => c.statut === 'RETIREE').length})</option>
                      <option value="ALL">Toutes les candidatures ({candidatures.length})</option>
                    </select>
                  </div>
                </div>
                <div className="widget-content">
                  <div className="row">
                    {filteredCandidatures.map((c) => {
                      const candPassage = passagesTests.find((p) => p.candidatureId === c.id);
                      const existingInterview = entretiens.find((ent) => ent.candidatureId === c.id && ent.statut !== 'ANNULE');
                      const offerObj = offres.find((o) => o.id === c.offreId);
                      const hasRequiredTest =
                        !!offerObj?.testTechniqueId ||
                        testsTechniques.some((t) => t.offreId === c.offreId && (t.publie ?? t.statut === 'PUBLIE'));
                      const waitingForTest =
                        hasRequiredTest &&
                        !candPassage &&
                        (c.statut === 'EN_ATTENTE' || c.statut === 'EN_COURS_EXAMEN');
                      const cvHref = resolveFileUrl(c.cvUrlSpecifique || c.candidatCvUrl);
                      return (
                      <div key={c.id} className="candidate-block-three col-lg-12 col-md-12 col-sm-12">
                        <div className="inner-box" style={c.statut === 'RETIREE' ? { opacity: 0.78, background: '#f8fafc' } : undefined}>
                          <div className="content">
                            <figure className="image">
                              <img
                                src={resolveFileUrl(c.candidatPhotoUrl) || getCandidateAvatar(c.candidatId)}
                                alt={c.candidatNom}
                                onError={(e) => {
                                  e.currentTarget.onerror = null;
                                  e.currentTarget.src = getCandidateAvatar(c.candidatId);
                                }}
                                style={{ width: '70px', height: '70px', objectFit: 'cover', borderRadius: '50%' }}
                              />
                            </figure>
                            <h4 className="name">
                              <a
                                href="#candidate-profile"
                                onClick={(e) => {
                                  e.preventDefault();
                                  setSelectedCandidateProfile(c);
                                }}
                              >
                                {c.candidatNom}
                              </a>{' '}
                              <StatusBadge status={c.statut} />
                            </h4>
                            <ul className="candidate-info">
                              <li className="designation">{c.offreTitre}</li>
                              <li>
                                <span className="icon la la-envelope"></span> {c.candidatEmail}
                              </li>
                              {candPassage && (
                                <li style={{ fontWeight: 700, color: candPassage.reussi ? '#059669' : '#dc2626' }}>
                                  📝 Test QCM : {candPassage.score}% ({candPassage.bonnesReponses}/{candPassage.totalQuestions})
                                </li>
                              )}
                              {waitingForTest && (
                                <li style={{ fontWeight: 700, color: '#b45309' }}>
                                  ⏳ En attente du test QCM du candidat
                                </li>
                              )}
                            </ul>
                            {c.candidatCompetences && (
                              <ul className="post-tags" style={{ marginTop: '8px' }}>
                                {c.candidatCompetences
                                  .split(',')
                                  .slice(0, 6)
                                  .map((skill, idx) => (
                                    <li key={idx}>
                                      <a href="#!">{skill.trim()}</a>
                                    </li>
                                  ))}
                              </ul>
                            )}
                            {c.lettreMotivation && (
                              <p style={{ fontSize: '13px', color: '#696969', marginTop: '10px', marginBottom: 0 }}>
                                <strong>Motivation :</strong> {c.lettreMotivation}
                              </p>
                            )}
                          </div>

                          <div className="option-box">
                            <ul className="option-list">
                              {cvHref && (
                                <li>
                                  <a
                                    href={cvHref}
                                    target="_blank"
                                    rel="noreferrer"
                                    data-text="Télécharger / Voir CV PDF"
                                    title="Consulter le CV PDF"
                                    style={{
                                      display: 'inline-flex',
                                      alignItems: 'center',
                                      justifyContent: 'center',
                                      width: '30px',
                                      height: '30px',
                                      background: 'rgba(25, 103, 210, 0.07)',
                                      color: '#1967d2',
                                      borderRadius: '8px',
                                    }}
                                  >
                                    <span className="la la-file-pdf"></span>
                                  </a>
                                </li>
                              )}
                              {c.statut !== 'ACCEPTEE' && c.statut !== 'REFUSEE' && c.statut !== 'RETIREE' ? (
                                <>
                                  {!waitingForTest && !existingInterview && (
                                    <li>
                                      <button
                                        onClick={() => setScheduleTarget(c)}
                                        data-text="Planifier un entretien"
                                        title="Planifier un entretien"
                                      >
                                        <span className="la la-calendar-plus"></span>
                                      </button>
                                    </li>
                                  )}
                                  {c.statut === 'EN_ATTENTE' && (
                                    <li>
                                      <button
                                        onClick={() =>
                                          handleUpdateCandidatureStatus(
                                            c.id,
                                            'EN_COURS_EXAMEN',
                                            'Votre profil est actuellement étudié par notre équipe technique.'
                                          )
                                        }
                                        data-text="Marquer en cours d'examen"
                                        title="Marquer en cours d'examen"
                                      >
                                        <span className="la la-eye"></span>
                                      </button>
                                    </li>
                                  )}
                                  {!waitingForTest && (
                                    <li>
                                      <button
                                        onClick={() =>
                                          handleUpdateCandidatureStatus(
                                            c.id,
                                            'ACCEPTEE',
                                            'Candidature retenue par notre équipe de recrutement.'
                                          )
                                        }
                                        data-text="Accepter la candidature"
                                        title="Accepter la candidature"
                                      >
                                        <span className="la la-check"></span>
                                      </button>
                                    </li>
                                  )}
                                  <li>
                                    <button
                                      onClick={() =>
                                        handleUpdateCandidatureStatus(
                                          c.id,
                                          'REFUSEE',
                                          'Nous avons retenu un autre profil pour ce poste.'
                                        )
                                      }
                                      data-text="Refuser la candidature"
                                      title="Refuser la candidature"
                                    >
                                      <span className="la la-times-circle"></span>
                                    </button>
                                  </li>
                                </>
                              ) : (
                                <li style={{ marginRight: '8px' }}>
                                  <span
                                    style={{
                                      display: 'inline-flex',
                                      alignItems: 'center',
                                      gap: '5px',
                                      padding: '4px 12px',
                                      borderRadius: '20px',
                                      fontSize: '12px',
                                      fontWeight: 700,
                                      background:
                                        c.statut === 'ACCEPTEE'
                                          ? '#ecfdf5'
                                          : c.statut === 'RETIREE'
                                          ? '#f1f5f9'
                                          : '#fef2f2',
                                      color:
                                        c.statut === 'ACCEPTEE'
                                          ? '#059669'
                                          : c.statut === 'RETIREE'
                                          ? '#475569'
                                          : '#dc2626',
                                      border: `1px solid ${
                                        c.statut === 'ACCEPTEE'
                                          ? '#a7f3d0'
                                          : c.statut === 'RETIREE'
                                          ? '#cbd5e1'
                                          : '#fecaca'
                                      }`,
                                    }}
                                  >
                                    <i
                                      className={
                                        c.statut === 'ACCEPTEE'
                                          ? 'la la-check-circle'
                                          : c.statut === 'RETIREE'
                                          ? 'la la-undo'
                                          : 'la la-times-circle'
                                      }
                                    ></i>
                                    {c.statut === 'ACCEPTEE'
                                      ? 'Candidature acceptée'
                                      : c.statut === 'RETIREE'
                                      ? 'Retirée par le candidat'
                                      : 'Candidature refusée'}
                                  </span>
                                </li>
                              )}
                            </ul>
                          </div>
                        </div>
                      </div>
                      );
                    })}
                  </div>
                </div>
              </div>
            </div>
          </div>
        </div>
      )}

      {/* Onglet Tests Techniques QCM */}
      {activeTab === 'tests' && (
        <div className="row">
          <div className="col-lg-12">
            <div className="ls-widget">
              <div className="tabs-box">
                <div className="widget-title" style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', flexWrap: 'wrap', gap: '10px' }}>
                  <div>
                    <h4 style={{ margin: 0 }}>Tests Techniques QCM ({testsTechniques.length})</h4>
                    <p style={{ margin: '4px 0 0', fontSize: '13px', color: '#64748b' }}>
                      Créez vos propres questions QCM, définissez la bonne réponse, la durée et le seuil de réussite, puis publiez vos tests pour vos candidats.
                    </p>
                  </div>
                  <div style={{ display: 'flex', gap: '10px', flexWrap: 'wrap' }}>
                    <button
                      type="button"
                      onClick={() => openTestStudio(undefined, undefined)}
                      className="theme-btn btn-style-one"
                      style={{ padding: '9px 18px', fontSize: '13px', display: 'inline-flex', alignItems: 'center', gap: '8px', border: 'none', cursor: 'pointer' }}
                    >
                      <i className="la la-plus"></i>
                      Créer un Test Technique QCM
                    </button>
                  </div>
                </div>

                <div className="widget-content">
                  {testsTechniques.length === 0 ? (
                    <div style={{ textAlign: 'center', padding: '40px 20px', background: '#f8fafc', borderRadius: '14px', border: '1px dashed #cbd5e1' }}>
                      <div style={{ fontSize: '42px', marginBottom: '10px' }}>📝</div>
                      <h5 style={{ fontWeight: 700, color: '#0f172a' }}>Aucun test technique n’est encore configuré</h5>
                      <p style={{ color: '#64748b', maxWidth: '520px', margin: '6px auto 16px', fontSize: '14px' }}>
                        Créez vos questionnaires QCM dans votre bibliothèque. Vous pourrez ensuite les associer à n’importe quelle offre d’emploi lors de sa publication.
                      </p>
                      <button
                        type="button"
                        onClick={() => openTestStudio(undefined, undefined)}
                        className="theme-btn btn-style-one"
                        style={{ padding: '10px 22px', border: 'none', cursor: 'pointer' }}
                      >
                        + Créer mon premier Test QCM
                      </button>
                    </div>
                  ) : (
                    <div className="table-outer">
                      <table className="default-table manage-job-table">
                        <thead>
                          <tr>
                            <th>Titre du Test</th>
                            <th>Offre(s) associée(s)</th>
                            <th>Questions</th>
                            <th>Durée & Seuil</th>
                            <th>Statut</th>
                            <th>Passages</th>
                            <th>Date</th>
                            <th style={{ textAlign: 'right' }}>Actions</th>
                          </tr>
                        </thead>
                        <tbody>
                          {testsTechniques.map((t) => {
                            const isPublie = t.publie ?? (t.statut === 'PUBLIE');
                            const linkedOffers = offres.filter((o) => o.testTechniqueId === t.id || o.id === t.offreId);
                            return (
                              <tr key={t.id}>
                                <td>
                                  <h6 style={{ fontWeight: 700, margin: 0 }}>{t.titre}</h6>
                                  {t.description && (
                                    <span className="info" style={{ display: 'block', marginTop: '3px', color: '#64748b' }}>
                                      {t.description}
                                    </span>
                                  )}
                                </td>
                                <td>
                                  {linkedOffers.length > 0 ? (
                                    <span style={{ fontWeight: 600, color: '#1e293b', fontSize: '13px' }}>
                                      {linkedOffers.map((o) => o.titre).join(', ')}
                                    </span>
                                  ) : (
                                    <span style={{ fontSize: '12px', color: '#64748b', fontStyle: 'italic' }}>
                                      Bibliothèque (disponible)
                                    </span>
                                  )}
                                </td>
                                <td>
                                  <span style={{ fontWeight: 700, color: '#4f46e5', background: '#eef2ff', padding: '3px 8px', borderRadius: '8px', fontSize: '13px' }}>
                                    {t.questions?.length || 0} question(s)
                                  </span>
                                </td>
                                <td>
                                  <div style={{ fontSize: '13px', color: '#475569' }}>
                                    ⏱️ {t.dureeMinutes} min · Seuil : <strong>{t.scoreMinimum}%</strong>
                                  </div>
                                </td>
                                <td>
                                  <span
                                    style={{
                                      display: 'inline-flex',
                                      alignItems: 'center',
                                      gap: '5px',
                                      padding: '4px 10px',
                                      borderRadius: '16px',
                                      fontSize: '12px',
                                      fontWeight: 700,
                                      background: isPublie ? '#dcfce7' : '#fef3c7',
                                      color: isPublie ? '#15803d' : '#b45309',
                                      border: `1px solid ${isPublie ? '#86efac' : '#fde68a'}`,
                                    }}
                                  >
                                    <span style={{ width: '6px', height: '6px', borderRadius: '50%', background: isPublie ? '#16a34a' : '#d97706' }}></span>
                                    {isPublie ? 'PUBLIÉ' : 'BROUILLON'}
                                  </span>
                                </td>
                                <td>
                                  <span style={{ background: '#e0e7ff', color: '#3730a3', padding: '3px 10px', borderRadius: '12px', fontWeight: 600, fontSize: '13px' }}>
                                    {t.nombrePassages || 0} candidat(s)
                                  </span>
                                </td>
                                <td style={{ fontSize: '13px', color: '#64748b' }}>
                                  {new Date(t.dateCreation).toLocaleDateString('fr-FR')}
                                </td>
                                <td style={{ textAlign: 'right' }}>
                                  <div style={{ display: 'inline-flex', gap: '6px', alignItems: 'center', flexWrap: 'wrap', justifyContent: 'flex-end' }}>
                                    <button
                                      type="button"
                                      onClick={() => openTestStudio(t)}
                                      title="Modifier les questions"
                                      style={{
                                        padding: '6px 12px',
                                        borderRadius: '8px',
                                        border: '1px solid #cbd5e1',
                                        background: '#ffffff',
                                        color: '#334155',
                                        fontSize: '12px',
                                        fontWeight: 600,
                                        cursor: 'pointer',
                                        display: 'inline-flex',
                                        alignItems: 'center',
                                        gap: '4px',
                                      }}
                                    >
                                      ✏️ Modifier
                                    </button>
                                    {!isPublie && (
                                      <button
                                        type="button"
                                        onClick={() => handleQuickPublishTest(t.id)}
                                        title="Publier le test pour les candidats"
                                        style={{
                                          padding: '6px 12px',
                                          borderRadius: '8px',
                                          border: 'none',
                                          background: 'linear-gradient(135deg, #10b981, #059669)',
                                          color: '#ffffff',
                                          fontSize: '12px',
                                          fontWeight: 700,
                                          cursor: 'pointer',
                                          display: 'inline-flex',
                                          alignItems: 'center',
                                          gap: '4px',
                                        }}
                                      >
                                        🚀 Publier
                                      </button>
                                    )}
                                    {(!t.nombrePassages || t.nombrePassages === 0) && (
                                      <button
                                        type="button"
                                        onClick={() => handleDeleteTest(t.id)}
                                        title="Supprimer ce test"
                                        style={{
                                          padding: '6px 10px',
                                          borderRadius: '8px',
                                          border: '1px solid #fecaca',
                                          background: '#fef2f2',
                                          color: '#dc2626',
                                          fontSize: '12px',
                                          fontWeight: 600,
                                          cursor: 'pointer',
                                        }}
                                      >
                                        🗑️
                                      </button>
                                    )}
                                  </div>
                                </td>
                              </tr>
                            );
                          })}
                        </tbody>
                      </table>
                    </div>
                  )}

                  {/* Tableau des passages de tests par les candidats */}
                  {passagesTests.length > 0 && (
                    <div style={{ marginTop: '40px' }}>
                      <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: '14px', flexWrap: 'wrap', gap: '10px' }}>
                        <div>
                          <h5 style={{ fontWeight: 800, margin: 0, color: '#0f172a' }}>
                            📊 Réponses & Résultats des Candidats aux Tests QCM ({passagesTests.length})
                          </h5>
                          <p style={{ margin: '4px 0 0', fontSize: '13px', color: '#64748b' }}>
                            Consultez les réponses détaillées choisies par chaque candidat par rapport aux bonnes réponses.
                          </p>
                        </div>
                      </div>
                      <div className="table-outer">
                        <table className="default-table manage-job-table">
                          <thead>
                            <tr>
                              <th>Candidat</th>
                              <th>Test & Offre</th>
                              <th>Score Obtenu</th>
                              <th>Résultat</th>
                              <th>Date de passage</th>
                              <th style={{ textAlign: 'right' }}>Détails</th>
                            </tr>
                          </thead>
                          <tbody>
                            {passagesTests.map((pt) => (
                              <tr key={pt.id}>
                                <td>
                                  <h6 style={{ margin: 0, fontWeight: 700 }}>{pt.candidatNom}</h6>
                                  <span className="info" style={{ color: '#64748b', fontSize: '13px' }}>{pt.candidatEmail}</span>
                                </td>
                                <td>
                                  <h6 style={{ margin: 0, fontWeight: 600 }}>{pt.testTitre}</h6>
                                  <span className="info" style={{ color: '#2563eb', fontSize: '12px' }}>{pt.offreTitre}</span>
                                </td>
                                <td>
                                  <strong style={{ fontSize: '15px', color: pt.reussi ? '#059669' : '#dc2626' }}>
                                    {pt.score}% ({pt.bonnesReponses}/{pt.totalQuestions})
                                  </strong>
                                </td>
                                <td>
                                  <span style={{
                                    padding: '4px 10px',
                                    borderRadius: '12px',
                                    fontWeight: 700,
                                    fontSize: '12px',
                                    background: pt.reussi ? '#dcfce7' : '#fee2e2',
                                    color: pt.reussi ? '#15803d' : '#b91c1c',
                                  }}>
                                    {pt.reussi ? '✓ VALIDÉ' : '✗ ÉCHOUÉ'}
                                  </span>
                                </td>
                                <td style={{ fontSize: '13px', color: '#64748b' }}>
                                  {new Date(pt.datePassage).toLocaleDateString('fr-FR', {
                                    day: 'numeric',
                                    month: 'short',
                                    year: 'numeric',
                                    hour: '2-digit',
                                    minute: '2-digit',
                                  })}
                                </td>
                                <td style={{ textAlign: 'right' }}>
                                  <button
                                    type="button"
                                    onClick={() => handleViewPassageDetail(pt.id)}
                                    disabled={loadingPassageDetail === pt.id}
                                    style={{
                                      padding: '7px 14px',
                                      borderRadius: '8px',
                                      border: '1px solid #6366f1',
                                      background: '#eef2ff',
                                      color: '#4338ca',
                                      fontSize: '12px',
                                      fontWeight: 700,
                                      cursor: loadingPassageDetail === pt.id ? 'not-allowed' : 'pointer',
                                      display: 'inline-flex',
                                      alignItems: 'center',
                                      gap: '5px',
                                    }}
                                  >
                                    👁️ {loadingPassageDetail === pt.id ? 'Chargement...' : 'Voir les réponses du candidat'}
                                  </button>
                                </td>
                              </tr>
                            ))}
                          </tbody>
                        </table>
                      </div>
                    </div>
                  )}
                </div>
              </div>
            </div>
          </div>
        </div>
      )}

      {activeTab === 'interviews' && (
        <div className="row">
          <div className="col-lg-12">
            <div className="ls-widget">
              <div className="tabs-box">
                <div className="widget-title">
                  <h4>Agenda des entretiens de recrutement ({entretiens.length})</h4>
                </div>
                <div className="widget-content">
                  <div className="table-outer">
                    <table className="default-table manage-job-table">
                      <thead>
                        <tr>
                          <th>Candidat & Poste</th>
                          <th>Date & Horaire</th>
                          <th>Modalité & Lien Visio</th>
                          <th>Statut</th>
                          <th>Actions</th>
                        </tr>
                      </thead>
                      <tbody>
                        {entretiens.map((ent) => {
                          const mode = getInterviewMode(ent.typeEntretien);
                          const hasUrl = isHttpUrl(ent.lienOuLieu);
                          return (
                          <tr key={ent.id}>
                            <td>
                              <h6>{ent.candidatNom}</h6>
                              <span className="info">{ent.offreTitre}</span>
                            </td>
                            <td>
                              {new Date(ent.dateEntretien).toLocaleString('fr-FR', {
                                dateStyle: 'medium',
                                timeStyle: 'short',
                              })}
                            </td>
                            <td>
                              <strong>{ent.typeEntretien || 'Visioconférence'}</strong>
                              {ent.statut === 'PLANIFIE' ? (
                                <>
                                  <div style={{ marginTop: '6px', display: 'flex', gap: '6px', flexWrap: 'wrap' }}>
                                    {mode === 'video' && hasUrl && (
                                      <a
                                        href={ent.lienOuLieu}
                                        target="_blank"
                                        rel="noreferrer"
                                        className="theme-btn btn-style-one"
                                        style={{ padding: '4px 10px', fontSize: '11px', textDecoration: 'none' }}
                                      >
                                        <i className="la la-video" style={{ marginRight: '4px' }}></i>
                                        Rejoindre ↗
                                      </a>
                                    )}
                                    {mode === 'onsite' && ent.lienOuLieu && (
                                      <a
                                        href={getGoogleMapsUrl(ent.lienOuLieu)}
                                        target="_blank"
                                        rel="noreferrer"
                                        className="theme-btn btn-style-three"
                                        style={{ padding: '4px 10px', fontSize: '11px', textDecoration: 'none' }}
                                      >
                                        📍 Google Maps ↗
                                      </a>
                                    )}
                                    {mode === 'phone' && ent.lienOuLieu && (
                                      <a
                                        href={`tel:${ent.lienOuLieu}`}
                                        className="theme-btn btn-style-three"
                                        style={{ padding: '4px 10px', fontSize: '11px', textDecoration: 'none' }}
                                      >
                                        📞 {ent.lienOuLieu}
                                      </a>
                                    )}
                                    {ent.lienOuLieu && (
                                      <button
                                        type="button"
                                        onClick={() => {
                                          navigator.clipboard.writeText(ent.lienOuLieu || '');
                                          toast.success('Copié dans le presse-papier !');
                                        }}
                                        className="theme-btn btn-style-three"
                                        style={{ padding: '4px 10px', fontSize: '11px', cursor: 'pointer', border: 'none' }}
                                      >
                                        📋 Copier
                                      </button>
                                    )}
                                    <button
                                      type="button"
                                      onClick={() => downloadInterviewIcs(ent)}
                                      className="theme-btn btn-style-three"
                                      style={{ padding: '4px 10px', fontSize: '11px', cursor: 'pointer', border: 'none' }}
                                      title="Ajouter à Google Calendar / Outlook (.ics)"
                                    >
                                      📅 .ics
                                    </button>
                                  </div>
                                  {ent.lienOuLieu && mode !== 'phone' && (
                                    <div style={{ fontSize: '11px', color: '#475569', marginTop: '4px', wordBreak: 'break-all' }}>
                                      {hasUrl ? (
                                        <a href={ent.lienOuLieu} target="_blank" rel="noreferrer" style={{ color: '#1967d2' }}>
                                          {ent.lienOuLieu}
                                        </a>
                                      ) : (
                                        <span>📍 {ent.lienOuLieu}</span>
                                      )}
                                    </div>
                                  )}
                                </>
                              ) : (
                                <div style={{ marginTop: '6px' }}>
                                  <span
                                    style={{
                                      display: 'inline-block',
                                      padding: '3px 8px',
                                      borderRadius: '6px',
                                      background: '#f1f5f9',
                                      color: '#64748b',
                                      fontSize: '11px',
                                      fontWeight: 600,
                                    }}
                                  >
                                    {ent.statut === 'TERMINE'
                                      ? '🔒 Entretien terminé — lien désactivé'
                                      : '🚫 Entretien annulé — lien désactivé'}
                                  </span>
                                  {ent.lienOuLieu && (
                                    <div
                                      style={{
                                        fontSize: '11px',
                                        color: '#94a3b8',
                                        marginTop: '4px',
                                        wordBreak: 'break-all',
                                        textDecoration: 'line-through',
                                        userSelect: 'none',
                                      }}
                                    >
                                      {ent.lienOuLieu}
                                    </div>
                                  )}
                                </div>
                              )}
                              {ent.commentaire && (
                                <div style={{ fontSize: '12px', color: '#696969', marginTop: '4px' }}>
                                  {ent.commentaire}
                                </div>
                              )}
                            </td>
                            <td>
                              <StatusBadge status={ent.statut} />
                            </td>
                            <td>
                              {ent.statut === 'PLANIFIE' ? (
                                <div className="option-box">
                                  <ul className="option-list">
                                    <li>
                                      <button
                                        onClick={() => handleEditInterviewMeetingLink(ent)}
                                        data-text="Reprogrammer / Modifier"
                                        title="Reprogrammer la date ou modifier le lien / lieu"
                                      >
                                        <span className="la la-edit"></span>
                                      </button>
                                    </li>
                                    <li>
                                      <button
                                        onClick={() => handleUpdateInterviewStatus(ent.id, 'TERMINE')}
                                        data-text="Marquer comme terminé"
                                        title="Marquer comme terminé"
                                      >
                                        <span className="la la-check"></span>
                                      </button>
                                    </li>
                                    <li>
                                      <button
                                        onClick={() => handleUpdateInterviewStatus(ent.id, 'ANNULE')}
                                        data-text="Annuler l'entretien"
                                        title="Annuler l'entretien"
                                      >
                                        <span className="la la-times-circle"></span>
                                      </button>
                                    </li>
                                  </ul>
                                </div>
                              ) : (
                                <span style={{ fontSize: '12px', color: '#64748b', fontWeight: 600 }}>
                                  🔒 Clôturé
                                </span>
                              )}
                            </td>
                          </tr>
                          );
                        })}
                      </tbody>
                    </table>
                  </div>
                </div>
              </div>
            </div>
          </div>
        </div>
      )}

      {activeTab === 'company-profile' && (
        <div className="row">
          <div className="col-lg-12">
            <div className="ls-widget">
              <div className="tabs-box">
                <div className="widget-title">
                  <h4>Profil de l’entreprise & Logo Officiel</h4>
                </div>

                <div className="widget-content">
                  <div
                    className="uploading-outer"
                    style={{
                      alignItems: 'center',
                      gap: '20px',
                      flexWrap: 'wrap',
                      background: '#f8fafc',
                      padding: '20px',
                      borderRadius: '14px',
                      border: '1px solid #e2e8f0',
                    }}
                  >
                    <img
                      src={resolveFileUrl(entreprise?.logoUrl) || '/images/resource/company-1.png'}
                      alt={entreprise?.nomEntreprise || 'Logo'}
                      style={{
                        width: '84px',
                        height: '84px',
                        objectFit: 'contain',
                        borderRadius: '14px',
                        border: '2px solid #6366f1',
                        padding: '8px',
                        background: '#ffffff',
                      }}
                    />
                    <div className="uploadButton">
                      <input
                        className="uploadButton-input"
                        type="file"
                        accept="image/*"
                        id="upload-logo"
                        onChange={handleLogoUpload}
                      />
                      <label className="uploadButton-button ripple-effect" htmlFor="upload-logo">
                        {uploadingLogo ? 'Téléchargement...' : 'Télécharger un logo personnalisé'}
                      </label>
                      <span className="uploadButton-file-name"></span>
                    </div>
                    <div>
                      <div style={{ fontSize: '12px', fontWeight: 700, color: '#334155', marginBottom: '8px' }}>
                        ⚡ Ou choisir un logo HD intégré en 1 clic :
                      </div>
                      <div style={{ display: 'flex', gap: '8px', flexWrap: 'wrap' }}>
                        {[
                          '/images/resource/company-1.png',
                          '/images/resource/company-2.png',
                          '/images/resource/company-3.png',
                          '/images/resource/company-4.png',
                          '/images/resource/company-5.png',
                          '/images/resource/company-6.png',
                        ].map((logoUrl, idx) => (
                          <button
                            key={logoUrl}
                            type="button"
                            onClick={() => handleSelectPresetLogo(logoUrl)}
                            title={`Appliquer le logo #${idx + 1}`}
                            style={{
                              width: '44px',
                              height: '44px',
                              borderRadius: '10px',
                              border:
                                entreprise?.logoUrl === logoUrl
                                  ? '2px solid #4f46e5'
                                  : '1px solid #cbd5e1',
                              background: '#ffffff',
                              padding: '4px',
                              cursor: 'pointer',
                            }}
                          >
                            <img
                              src={logoUrl}
                              alt={`Logo ${idx + 1}`}
                              style={{ width: '100%', height: '100%', objectFit: 'contain' }}
                            />
                          </button>
                        ))}
                      </div>
                    </div>
                  </div>

                  <form onSubmit={handleSaveCompanyProfile} className="default-form">
                    <div className="row">
                      <div className="form-group col-lg-6 col-md-12">
                        <label>Nom de l’entreprise *</label>
                        <input
                          type="text"
                          required
                          value={compForm.nomEntreprise}
                          onChange={(e) =>
                            setCompForm({ ...compForm, nomEntreprise: e.target.value })
                          }
                        />
                      </div>

                      <div className="form-group col-lg-6 col-md-12">
                        <label>Secteur d’activité</label>
                        <input
                          type="text"
                          value={compForm.secteur}
                          onChange={(e) => setCompForm({ ...compForm, secteur: e.target.value })}
                        />
                      </div>

                      <div className="form-group col-lg-6 col-md-12">
                        <label>Adresse du siège</label>
                        <input
                          type="text"
                          value={compForm.adresse}
                          onChange={(e) => setCompForm({ ...compForm, adresse: e.target.value })}
                        />
                      </div>

                      <div className="form-group col-lg-6 col-md-12">
                        <label>Site Web</label>
                        <input
                          type="text"
                          value={compForm.siteWeb}
                          onChange={(e) => setCompForm({ ...compForm, siteWeb: e.target.value })}
                        />
                      </div>

                      <div className="form-group col-lg-6 col-md-12">
                        <label>Taille de l’entreprise</label>
                        <input
                          type="text"
                          value={compForm.tailleEntreprise}
                          onChange={(e) =>
                            setCompForm({ ...compForm, tailleEntreprise: e.target.value })
                          }
                          placeholder="Ex: 50 - 200 collaborateurs"
                        />
                      </div>

                      <div className="form-group col-lg-6 col-md-12">
                        <label>Téléphone recruteur</label>
                        <input
                          type="text"
                          value={compForm.telephone}
                          onChange={(e) => setCompForm({ ...compForm, telephone: e.target.value })}
                        />
                      </div>

                      <div className="form-group col-lg-12 col-md-12">
                        <label>Présentation de l’entreprise</label>
                        <textarea
                          rows={4}
                          value={compForm.description}
                          onChange={(e) =>
                            setCompForm({ ...compForm, description: e.target.value })
                          }
                        />
                      </div>

                      <div className="form-group col-lg-12 col-md-12">
                        <button type="submit" className="theme-btn btn-style-one">
                          Enregistrer le profil entreprise
                        </button>
                      </div>
                    </div>
                  </form>
                </div>
              </div>
            </div>
          </div>
        </div>
      )}

      {/* Modal: Create/Edit Offer */}
      {showOfferModal && (
        <div className="superio-modal-backdrop">
          <div className="superio-modal-card" style={{ width: '95vw', maxWidth: '750px', maxHeight: '90vh', overflowY: 'auto' }}>
            <div
              style={{
                display: 'flex',
                justifyContent: 'space-between',
                alignItems: 'center',
                marginBottom: '20px',
                flexWrap: 'wrap',
                gap: '10px',
              }}
            >
              <h4 style={{ margin: 0, fontWeight: 700 }}>
                {editingOffer ? 'Modifier l’offre d’emploi' : 'Publier une nouvelle offre d’emploi'}
              </h4>
              <div style={{ display: 'flex', alignItems: 'center', gap: '10px' }}>
                <button
                  onClick={() => setShowOfferModal(false)}
                  style={{ background: 'none', border: 'none', fontSize: '20px', cursor: 'pointer' }}
                >
                  ✕
                </button>
              </div>
            </div>

            <form onSubmit={handleSaveOffer} className="default-form">
              <div className="row">
                <div className="form-group col-lg-6 col-md-12">
                  <label>Titre du poste *</label>
                  <input
                    type="text"
                    required
                    value={offerForm.titre}
                    onChange={(e) => setOfferForm({ ...offerForm, titre: e.target.value })}
                  />
                </div>
                <div className="form-group col-lg-6 col-md-12">
                  <label>Localisation *</label>
                  <input
                    type="text"
                    required
                    value={offerForm.localisation}
                    onChange={(e) => setOfferForm({ ...offerForm, localisation: e.target.value })}
                  />
                </div>
                <div className="form-group col-lg-4 col-md-12">
                  <label>Type de contrat</label>
                  <select
                    value={offerForm.typeContrat}
                    onChange={(e) => setOfferForm({ ...offerForm, typeContrat: e.target.value })}
                  >
                    <option value="CDI">CDI</option>
                    <option value="CDD">CDD</option>
                    <option value="Stage">Stage</option>
                    <option value="Alternance">Alternance</option>
                    <option value="Freelance">Freelance</option>
                  </select>
                </div>
                <div className="form-group col-lg-4 col-md-12">
                  <label>Mode de travail</label>
                  <select
                    value={offerForm.modeTravail}
                    onChange={(e) => setOfferForm({ ...offerForm, modeTravail: e.target.value })}
                  >
                    <option value="Hybride">Hybride</option>
                    <option value="Télétravail">Télétravail</option>
                    <option value="Présentiel">Présentiel</option>
                  </select>
                </div>
                <div className="form-group col-lg-4 col-md-12">
                  <label>Catégorie</label>
                  <select
                    value={offerForm.categorie}
                    onChange={(e) => setOfferForm({ ...offerForm, categorie: e.target.value })}
                  >
                    <option value="Ingénierie & Tech">Ingénierie & Tech</option>
                    <option value="Data & IA">Data & IA</option>
                    <option value="Design & Produit">Design & Produit</option>
                  </select>
                </div>
                <div className="form-group col-lg-4 col-md-12">
                  <label>Salaire min (€/an)</label>
                  <input
                    type="number"
                    min={0}
                    value={offerForm.salaire}
                    onChange={(e) => setOfferForm({ ...offerForm, salaire: e.target.value })}
                  />
                </div>
                <div className="form-group col-lg-4 col-md-12">
                  <label>Salaire max (€/an)</label>
                  <input
                    type="number"
                    min={offerForm.salaire ? Number(offerForm.salaire) : 0}
                    value={offerForm.salaireMax}
                    onChange={(e) => setOfferForm({ ...offerForm, salaireMax: e.target.value })}
                  />
                </div>
                <div className="form-group col-lg-4 col-md-12">
                  <label>Statut de l’offre</label>
                  <select
                    value={offerForm.statut}
                    onChange={(e) => setOfferForm({ ...offerForm, statut: e.target.value })}
                  >
                    <option value="ACTIVE">Active (Publiée)</option>
                    <option value="FERMEE">Clôturée</option>
                    <option value="BROUILLON">Brouillon</option>
                  </select>
                </div>
                <div className="form-group col-lg-4 col-md-12">
                  <label>Date d’expiration (optionnel)</label>
                  <input
                    type="date"
                    min={new Date().toISOString().slice(0, 10)}
                    value={offerForm.dateExpiration}
                    onChange={(e) => setOfferForm({ ...offerForm, dateExpiration: e.target.value })}
                  />
                </div>
                <div className="form-group col-lg-12 col-md-12">
                  <label>Compétences requises (séparées par des virgules)</label>
                  <input
                    type="text"
                    value={offerForm.competencesRequises}
                    onChange={(e) =>
                      setOfferForm({ ...offerForm, competencesRequises: e.target.value })
                    }
                  />
                </div>
                <div className="form-group col-lg-12 col-md-12">
                  <label>Description du poste *</label>
                  <textarea
                    rows={3}
                    required
                    value={offerForm.description}
                    onChange={(e) => setOfferForm({ ...offerForm, description: e.target.value })}
                  />
                </div>
                <div className="form-group col-lg-6 col-md-12">
                  <label>Responsabilités & Missions</label>
                  <textarea
                    rows={3}
                    value={offerForm.missions}
                    onChange={(e) => setOfferForm({ ...offerForm, missions: e.target.value })}
                  />
                </div>
                <div className="form-group col-lg-6 col-md-12">
                  <label>Profil recherché</label>
                  <textarea
                    rows={3}
                    value={offerForm.profilRecherche}
                    onChange={(e) =>
                      setOfferForm({ ...offerForm, profilRecherche: e.target.value })
                    }
                  />
                </div>
                <div className="form-group col-lg-12 col-md-12">
                  <div
                    style={{
                      background: '#f8fafc',
                      border: '1px solid #e2e8f0',
                      borderRadius: '12px',
                      padding: '16px',
                    }}
                  >
                    <label style={{ fontWeight: 700, color: '#0f172a', marginBottom: '10px', display: 'block' }}>
                      📝 Test technique QCM pour cette offre
                    </label>
                    <div style={{ display: 'flex', gap: '10px', flexWrap: 'wrap', marginBottom: offerForm.hasTest ? '14px' : '0' }}>
                      <button
                        type="button"
                        onClick={() => setOfferForm({ ...offerForm, hasTest: false, testTechniqueId: '' })}
                        className={`theme-btn ${!offerForm.hasTest ? 'btn-style-one' : 'btn-style-three'}`}
                        style={{ padding: '8px 16px', fontSize: '13px', border: 'none', cursor: 'pointer' }}
                      >
                        Sans test technique
                      </button>
                      <button
                        type="button"
                        onClick={() => setOfferForm({ ...offerForm, hasTest: true })}
                        className={`theme-btn ${offerForm.hasTest ? 'btn-style-one' : 'btn-style-three'}`}
                        style={{ padding: '8px 16px', fontSize: '13px', border: 'none', cursor: 'pointer' }}
                      >
                        Avec un test technique QCM
                      </button>
                    </div>

                    {offerForm.hasTest && (() => {
                      const publishedTests = testsTechniques.filter((t) => t.publie ?? (t.statut === 'PUBLIE'));
                      if (publishedTests.length === 0) {
                        return (
                          <div
                            style={{
                              background: '#fffbeb',
                              border: '1px solid #fde68a',
                              borderRadius: '10px',
                              padding: '14px',
                              color: '#92400e',
                              fontSize: '13px',
                            }}
                          >
                            <div style={{ fontWeight: 700, marginBottom: '4px' }}>
                              ⚠️ Votre liste de tests techniques publiés est vide.
                            </div>
                            <p style={{ margin: '0 0 10px', color: '#78350f', fontSize: '13px' }}>
                              Vous devez d’abord créer et publier au moins un test technique QCM avant de pouvoir l’associer à cette offre.
                            </p>
                            <button
                              type="button"
                              onClick={() => openTestStudio(undefined, undefined)}
                              className="theme-btn btn-style-one"
                              style={{ padding: '7px 14px', fontSize: '12px', border: 'none', cursor: 'pointer' }}
                            >
                              + Créer un test technique maintenant
                            </button>
                          </div>
                        );
                      }
                      return (
                        <div>
                          <label style={{ fontSize: '12px', fontWeight: 700, color: '#334155', marginBottom: '6px', display: 'block' }}>
                            Sélectionnez un test technique dans votre liste *
                          </label>
                          <div style={{ display: 'flex', gap: '8px', flexWrap: 'wrap', alignItems: 'center' }}>
                            <select
                              required
                              value={offerForm.testTechniqueId}
                              onChange={(e) => setOfferForm({ ...offerForm, testTechniqueId: e.target.value })}
                              style={{ flex: 1, minWidth: '220px' }}
                            >
                              <option value="">-- Choisissez un test QCM publié --</option>
                              {publishedTests.map((t) => (
                                <option key={t.id} value={String(t.id)}>
                                  {t.titre} ({t.questions?.length || 0} question(s) · {t.dureeMinutes} min · Seuil {t.scoreMinimum}%)
                                </option>
                              ))}
                            </select>
                            <button
                              type="button"
                              onClick={() => openTestStudio(undefined, undefined)}
                              className="theme-btn btn-style-three"
                              style={{ padding: '9px 14px', fontSize: '12px', border: 'none', cursor: 'pointer', whiteSpace: 'nowrap' }}
                            >
                              + Nouveau test
                            </button>
                          </div>
                        </div>
                      );
                    })()}
                  </div>
                </div>
                <div className="form-group col-lg-12 col-md-12" style={{ display: 'flex', justifyContent: 'flex-end', gap: '12px' }}>
                  <button
                    type="button"
                    onClick={() => setShowOfferModal(false)}
                    className="theme-btn btn-style-three"
                  >
                    Annuler
                  </button>
                  <button type="submit" className="theme-btn btn-style-one">
                    {editingOffer ? 'Enregistrer les modifications' : 'Publier l’offre'}
                  </button>
                </div>
              </div>
            </form>
          </div>
        </div>
      )}

      {/* Modal: Schedule Interview */}
      {scheduleTarget && (
        <div className="superio-modal-backdrop">
          <div className="superio-modal-card" style={{ width: '95vw', maxWidth: '550px', maxHeight: '90vh', overflowY: 'auto' }}>
            <h4 style={{ marginBottom: '5px', fontWeight: 600 }}>Planifier un entretien</h4>
            <p style={{ fontSize: '14px', color: '#696969', marginBottom: '20px' }}>
              Candidat : <strong>{scheduleTarget.candidatNom}</strong> ({scheduleTarget.offreTitre})
            </p>

            <form onSubmit={handleScheduleInterview} className="default-form">
              <div className="form-group">
                <label>Date et heure de l’entretien *</label>
                <input
                  type="datetime-local"
                  required
                  min={new Date(Date.now() - new Date().getTimezoneOffset() * 60000).toISOString().slice(0, 16)}
                  value={interviewForm.dateEntretien}
                  onChange={(e) =>
                    setInterviewForm({ ...interviewForm, dateEntretien: e.target.value })
                  }
                />
              </div>
              <div className="form-group">
                <label>Modalité d’entretien *</label>
                <select
                  value={interviewForm.typeEntretien}
                  onChange={(e) =>
                    setInterviewForm({
                      ...interviewForm,
                      typeEntretien: e.target.value,
                      lienOuLieu: '',
                    })
                  }
                >
                  <option value="Visioconférence">Visioconférence (Google Meet / Zoom / Teams / Salle gratuite)</option>
                  <option value="Présentiel (Sur site)">Présentiel (Dans nos locaux)</option>
                  <option value="Entretien téléphonique">Entretien téléphonique</option>
                </select>
              </div>
              {(() => {
                const mode = getInterviewMode(interviewForm.typeEntretien);
                return (
                  <div className="form-group">
                    <label>
                      {mode === 'video'
                        ? 'Lien de visioconférence *'
                        : mode === 'onsite'
                        ? 'Adresse exacte du rendez-vous *'
                        : 'Numéro de téléphone *'}
                    </label>
                    <input
                      type={mode === 'video' ? 'url' : 'text'}
                      required
                      value={interviewForm.lienOuLieu}
                      onChange={(e) =>
                        setInterviewForm({ ...interviewForm, lienOuLieu: e.target.value })
                      }
                      placeholder={
                        mode === 'video'
                          ? 'https://meet.google.com/... ou https://zoom.us/...'
                          : mode === 'onsite'
                          ? 'Ex: 15 Avenue Habib Bourguiba, Sousse'
                          : 'Ex: +216 73 000 000'
                      }
                    />
                    {mode === 'video' && (
                      <div style={{ marginTop: '8px', display: 'flex', alignItems: 'center', gap: '10px', flexWrap: 'wrap' }}>
                        <button
                          type="button"
                          onClick={() =>
                            setInterviewForm((prev) => ({
                              ...prev,
                              lienOuLieu: generateFreeMeetingUrl(scheduleTarget.offreTitre),
                            }))
                          }
                          className="theme-btn btn-style-three"
                          style={{ padding: '6px 12px', fontSize: '12px', border: 'none', cursor: 'pointer' }}
                        >
                          ⚡ Générer un lien vidéo gratuit (sans inscription)
                        </button>
                        <span style={{ fontSize: '11px', color: '#64748b' }}>
                          Ou collez votre lien Google Meet / Zoom / Teams.
                        </span>
                      </div>
                    )}
                  </div>
                );
              })()}
              <div className="form-group">
                <label>Commentaire / Instructions</label>
                <textarea
                  rows={3}
                  value={interviewForm.commentaire}
                  onChange={(e) =>
                    setInterviewForm({ ...interviewForm, commentaire: e.target.value })
                  }
                />
              </div>
              <div style={{ display: 'flex', justifyContent: 'flex-end', gap: '12px' }}>
                <button
                  type="button"
                  onClick={() => setScheduleTarget(null)}
                  className="theme-btn btn-style-three"
                >
                  Annuler
                </button>
                <button type="submit" className="theme-btn btn-style-one">
                  Confirmer l’entretien
                </button>
              </div>
            </form>
          </div>
        </div>
      )}

      {/* Modal: Candidate Profile Visualization */}
      {selectedCandidateProfile && (
        <div className="superio-modal-backdrop" onClick={() => setSelectedCandidateProfile(null)}>
          <div className="superio-modal-card" onClick={(e) => e.stopPropagation()} style={{ width: '95vw', maxWidth: '640px', maxHeight: '90vh', overflowY: 'auto' }}>
            <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: '20px' }}>
              <div style={{ display: 'flex', alignItems: 'center', gap: '14px' }}>
                <img
                  src={resolveFileUrl(selectedCandidateProfile.candidatPhotoUrl) || getCandidateAvatar(selectedCandidateProfile.candidatId)}
                  alt={selectedCandidateProfile.candidatNom}
                  onError={(e) => {
                    e.currentTarget.onerror = null;
                    e.currentTarget.src = getCandidateAvatar(selectedCandidateProfile.candidatId);
                  }}
                  style={{ width: '56px', height: '56px', borderRadius: '50%', objectFit: 'cover', border: '2px solid #2563eb' }}
                />
                <div>
                  <h4 style={{ margin: 0, fontWeight: 700 }}>{selectedCandidateProfile.candidatNom}</h4>
                  {selectedCandidateProfile.candidatTitre && (
                    <p style={{ margin: '4px 0 0', fontSize: '14px', color: '#2563eb', fontWeight: 600 }}>
                      {selectedCandidateProfile.candidatTitre}
                    </p>
                  )}
                </div>
              </div>
              <button
                onClick={() => setSelectedCandidateProfile(null)}
                style={{ background: 'none', border: 'none', fontSize: '22px', cursor: 'pointer' }}
              >
                ✕
              </button>
            </div>

            <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: '12px', marginBottom: '18px', background: '#f8fafc', padding: '16px', borderRadius: '12px' }}>
              <div>
                <small style={{ color: '#64748b' }}>Email</small>
                <div style={{ fontWeight: 600 }}>{selectedCandidateProfile.candidatEmail}</div>
              </div>
              <div>
                <small style={{ color: '#64748b' }}>Téléphone</small>
                <div style={{ fontWeight: 600 }}>{selectedCandidateProfile.candidatTelephone || 'Non renseigné'}</div>
              </div>
              <div>
                <small style={{ color: '#64748b' }}>Offre postulée</small>
                <div style={{ fontWeight: 600 }}>{selectedCandidateProfile.offreTitre}</div>
              </div>
              <div>
                <small style={{ color: '#64748b' }}>Statut actuel</small>
                <div><StatusBadge status={selectedCandidateProfile.statut} /></div>
              </div>
            </div>

            {selectedCandidateProfile.candidatCompetences && (
              <div style={{ marginBottom: '16px' }}>
                <h6 style={{ fontWeight: 600, marginBottom: '6px' }}>Compétences techniques</h6>
                <p style={{ fontSize: '14px', margin: 0 }}>{selectedCandidateProfile.candidatCompetences}</p>
              </div>
            )}

            {selectedCandidateProfile.candidatExperience && (
              <div style={{ marginBottom: '16px' }}>
                <h6 style={{ fontWeight: 600, marginBottom: '6px' }}>Expérience professionnelle</h6>
                <p style={{ fontSize: '14px', margin: 0 }}>{selectedCandidateProfile.candidatExperience}</p>
              </div>
            )}

            {selectedCandidateProfile.candidatFormation && (
              <div style={{ marginBottom: '16px' }}>
                <h6 style={{ fontWeight: 600, marginBottom: '6px' }}>Formation</h6>
                <p style={{ fontSize: '14px', margin: 0 }}>{selectedCandidateProfile.candidatFormation}</p>
              </div>
            )}

            {selectedCandidateProfile.lettreMotivation && (
              <div style={{ marginBottom: '16px' }}>
                <h6 style={{ fontWeight: 600, marginBottom: '6px' }}>Lettre de motivation</h6>
                <p style={{ fontSize: '14px', margin: 0, whiteSpace: 'pre-line' }}>{selectedCandidateProfile.lettreMotivation}</p>
              </div>
            )}

            {(selectedCandidateProfile.cvUrlSpecifique || selectedCandidateProfile.candidatCvUrl) && (() => {
              const resolvedCv = resolveFileUrl(selectedCandidateProfile.cvUrlSpecifique || selectedCandidateProfile.candidatCvUrl);
              return (
              <div
                style={{
                  marginBottom: '20px',
                  borderRadius: '10px',
                  overflow: 'hidden',
                  border: '1px solid #cbd5e1',
                }}
              >
                <div
                  style={{
                    background: '#1e293b',
                    color: '#f8fafc',
                    padding: '8px 14px',
                    fontSize: '12px',
                    fontWeight: 600,
                    display: 'flex',
                    justifyContent: 'space-between',
                    alignItems: 'center',
                  }}
                >
                  <span>📄 Aperçu direct du CV PDF ({selectedCandidateProfile.candidatNom})</span>
                  <a
                    href={resolvedCv}
                    target="_blank"
                    rel="noreferrer"
                    style={{ color: '#93c5fd', textDecoration: 'underline' }}
                  >
                    Ouvrir en plein écran ↗
                  </a>
                </div>
                <iframe
                  src={resolvedCv}
                  title="Aperçu CV Candidat"
                  style={{ width: '100%', height: '300px', border: 'none', background: '#fff' }}
                />
              </div>
              );
            })()}

            <div style={{ display: 'flex', justifyContent: 'flex-end', gap: '10px', flexWrap: 'wrap' }}>
              {(selectedCandidateProfile.cvUrlSpecifique || selectedCandidateProfile.candidatCvUrl) && (
                <a
                  href={resolveFileUrl(selectedCandidateProfile.cvUrlSpecifique || selectedCandidateProfile.candidatCvUrl)}
                  target="_blank"
                  rel="noreferrer"
                  className="theme-btn btn-style-three"
                >
                  <i className="la la-file-pdf" style={{ marginRight: '6px' }}></i>
                  Ouvrir le CV PDF
                </a>
              )}
              {(() => {
                const profileOffer = offres.find((o) => o.id === selectedCandidateProfile.offreId);
                const profileHasReqTest =
                  !!profileOffer?.testTechniqueId ||
                  testsTechniques.some(
                    (t) => t.offreId === selectedCandidateProfile.offreId && (t.publie ?? t.statut === 'PUBLIE')
                  );
                const profileHasPassed = passagesTests.some((p) => p.candidatureId === selectedCandidateProfile.id);
                const profileHasInterview = entretiens.some((ent) => ent.candidatureId === selectedCandidateProfile.id && ent.statut !== 'ANNULE');
                const profileWaitingTest = profileHasReqTest && !profileHasPassed;
                if (
                  selectedCandidateProfile.statut === 'ACCEPTEE' ||
                  selectedCandidateProfile.statut === 'REFUSEE' ||
                  selectedCandidateProfile.statut === 'RETIREE'
                ) {
                  return null;
                }
                if (profileHasInterview) {
                  return (
                    <span
                      style={{
                        display: 'inline-flex',
                        alignItems: 'center',
                        padding: '8px 14px',
                        borderRadius: '8px',
                        background: '#eff6ff',
                        border: '1px solid #bfdbfe',
                        color: '#1d4ed8',
                        fontSize: '12px',
                        fontWeight: 700,
                      }}
                    >
                      📅 Entretien déjà planifié pour cette candidature
                    </span>
                  );
                }
                if (profileWaitingTest) {
                  return (
                    <span
                      style={{
                        display: 'inline-flex',
                        alignItems: 'center',
                        padding: '8px 14px',
                        borderRadius: '8px',
                        background: '#fffbeb',
                        border: '1px solid #fde68a',
                        color: '#b45309',
                        fontSize: '12px',
                        fontWeight: 700,
                      }}
                    >
                      ⏳ En attente du test QCM du candidat avant entretien
                    </span>
                  );
                }
                return (
                  <button
                    type="button"
                    onClick={() => {
                      const target = selectedCandidateProfile;
                      setSelectedCandidateProfile(null);
                      setScheduleTarget(target);
                    }}
                    className="theme-btn btn-style-one"
                  >
                    <i className="la la-calendar-plus" style={{ marginRight: '6px' }}></i>
                    Planifier un entretien
                  </button>
                );
              })()}
            </div>
          </div>
        </div>
      )}

      {/* ========================================================================= */}
      {/* MODAL : ÉDITEUR MANUEL DE TEST TECHNIQUE QCM */}
      {/* ========================================================================= */}
      {studioOpen && (
        <div
          style={{
            position: 'fixed',
            inset: 0,
            background: 'rgba(15, 23, 42, 0.78)',
            backdropFilter: 'blur(6px)',
            display: 'flex',
            alignItems: 'center',
            justifyContent: 'center',
            zIndex: 99999,
            padding: '20px',
          }}
          onClick={() => setStudioOpen(false)}
        >
          <div
            style={{
              background: '#ffffff',
              borderRadius: '18px',
              maxWidth: '920px',
              width: '100%',
              maxHeight: '92vh',
              display: 'flex',
              flexDirection: 'column',
              boxShadow: '0 25px 60px -15px rgba(0, 0, 0, 0.4)',
              border: '1px solid #e2e8f0',
              overflow: 'hidden',
            }}
            onClick={(e) => e.stopPropagation()}
          >
            {/* Header */}
            <div
              style={{
                padding: '16px 24px',
                borderBottom: '1px solid #e2e8f0',
                display: 'flex',
                justifyContent: 'space-between',
                alignItems: 'center',
                background: '#f8fafc',
              }}
            >
              <div>
                <h4 style={{ margin: 0, fontSize: '18px', fontWeight: 800, color: '#0f172a' }}>
                  {editingTestId ? 'Modifier le Test Technique QCM' : 'Créer un Test Technique QCM'}
                </h4>
                <span style={{ fontSize: '12px', color: '#64748b' }}>
                  Rédigez vos propres questions, choix de réponses et indiquez la bonne réponse.
                </span>
              </div>
              <button
                type="button"
                onClick={() => setStudioOpen(false)}
                style={{
                  background: '#e2e8f0',
                  border: 'none',
                  borderRadius: '50%',
                  width: '34px',
                  height: '34px',
                  cursor: 'pointer',
                  fontWeight: 700,
                }}
              >
                ✕
              </button>
            </div>

            {/* Body */}
            <div style={{ padding: '22px 24px', overflowY: 'auto', flex: 1 }}>
              {/* Test Settings */}
              <div
                style={{
                  background: '#f8fafc',
                  border: '1px solid #e2e8f0',
                  borderRadius: '12px',
                  padding: '16px',
                  marginBottom: '20px',
                }}
              >
                <div style={{ marginBottom: '12px' }}>
                  <label style={{ display: 'block', fontSize: '12px', fontWeight: 700, color: '#334155', marginBottom: '6px' }}>
                    Titre du test *
                  </label>
                  <input
                    type="text"
                    value={studioTitre}
                    onChange={(e) => setStudioTitre(e.target.value)}
                    placeholder="Ex: Test Technique Java / React"
                    style={{ width: '100%', padding: '9px 12px', borderRadius: '8px', border: '1px solid #cbd5e1', background: '#fff', fontSize: '13px', boxSizing: 'border-box' }}
                  />
                </div>

                <div style={{ display: 'grid', gridTemplateColumns: '2fr 1fr 1fr', gap: '14px' }}>
                  <div>
                    <label style={{ display: 'block', fontSize: '12px', fontWeight: 700, color: '#334155', marginBottom: '6px' }}>
                      Description / Consignes (optionnel)
                    </label>
                    <input
                      type="text"
                      value={studioDescription}
                      onChange={(e) => setStudioDescription(e.target.value)}
                      placeholder="Ex: 1 seule bonne réponse par question"
                      style={{ width: '100%', padding: '9px 12px', borderRadius: '8px', border: '1px solid #cbd5e1', background: '#fff', fontSize: '13px', boxSizing: 'border-box' }}
                    />
                  </div>
                  <div>
                    <label style={{ display: 'block', fontSize: '12px', fontWeight: 700, color: '#334155', marginBottom: '6px' }}>
                      Durée (min) *
                    </label>
                    <input
                      type="number"
                      min={1}
                      max={240}
                      value={studioDuree}
                      onChange={(e) => setStudioDuree(Number(e.target.value))}
                      style={{ width: '100%', padding: '9px 12px', borderRadius: '8px', border: '1px solid #cbd5e1', background: '#fff', fontSize: '13px', boxSizing: 'border-box' }}
                    />
                  </div>
                  <div>
                    <label style={{ display: 'block', fontSize: '12px', fontWeight: 700, color: '#334155', marginBottom: '6px' }}>
                      Score min (%) *
                    </label>
                    <input
                      type="number"
                      min={0}
                      max={100}
                      value={studioScoreMin}
                      onChange={(e) => setStudioScoreMin(Number(e.target.value))}
                      style={{ width: '100%', padding: '9px 12px', borderRadius: '8px', border: '1px solid #cbd5e1', background: '#fff', fontSize: '13px', boxSizing: 'border-box' }}
                    />
                  </div>
                </div>
              </div>

              {/* Questions Header */}
              <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: '14px' }}>
                <h5 style={{ margin: 0, fontWeight: 800, color: '#0f172a', fontSize: '15px' }}>
                  Questions QCM ({studioQuestions.length})
                </h5>
                <button
                  type="button"
                  onClick={handleAddManualQuestion}
                  className="theme-btn btn-style-three"
                  style={{ padding: '7px 14px', fontSize: '13px', fontWeight: 700, border: 'none', cursor: 'pointer' }}
                >
                  + Ajouter une question
                </button>
              </div>

              {/* Question Cards */}
              {studioQuestions.map((q, qIdx) => (
                <div
                  key={q.id ?? qIdx}
                  style={{
                    border: '1px solid #e2e8f0',
                    borderRadius: '12px',
                    padding: '16px',
                    marginBottom: '16px',
                    background: '#ffffff',
                  }}
                >
                  <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: '10px' }}>
                    <span style={{ fontWeight: 800, fontSize: '13px', color: '#1967d2' }}>
                      Question #{qIdx + 1}
                    </span>
                    {studioQuestions.length > 1 && (
                      <button
                        type="button"
                        onClick={() => handleDeleteQuestion(qIdx)}
                        style={{
                          background: '#fef2f2',
                          color: '#dc2626',
                          border: '1px solid #fecaca',
                          borderRadius: '6px',
                          padding: '4px 10px',
                          fontSize: '12px',
                          fontWeight: 600,
                          cursor: 'pointer',
                        }}
                      >
                        Supprimer
                      </button>
                    )}
                  </div>

                  <input
                    type="text"
                    value={q.question}
                    onChange={(e) => handleUpdateQuestion(qIdx, { question: e.target.value })}
                    placeholder="Saisissez l’énoncé de la question..."
                    style={{
                      width: '100%',
                      padding: '10px 12px',
                      borderRadius: '8px',
                      border: '1px solid #cbd5e1',
                      fontSize: '14px',
                      fontWeight: 600,
                      marginBottom: '12px',
                      boxSizing: 'border-box',
                    }}
                  />

                  <div style={{ fontSize: '12px', color: '#64748b', marginBottom: '8px', fontWeight: 600 }}>
                    Choix de réponses (cochez la bonne réponse — au moins 2 choix requis) :
                  </div>
                  <div style={{ display: 'grid', gridTemplateColumns: '1fr 1fr', gap: '10px', marginBottom: '10px' }}>
                    {q.options.map((opt, optIdx) => {
                      const isCorrect = q.bonneReponse === optIdx;
                      return (
                        <div
                          key={optIdx}
                          style={{
                            display: 'flex',
                            alignItems: 'center',
                            gap: '8px',
                            padding: '6px 10px',
                            borderRadius: '8px',
                            border: isCorrect ? '1.5px solid #16a34a' : '1px solid #e2e8f0',
                            background: isCorrect ? '#f0fdf4' : '#f8fafc',
                          }}
                        >
                          <input
                            type="radio"
                            name={`correct-q-${qIdx}`}
                            checked={isCorrect}
                            onChange={() => handleUpdateQuestion(qIdx, { bonneReponse: optIdx })}
                            title="Définir comme bonne réponse"
                            style={{ cursor: 'pointer', width: '16px', height: '16px' }}
                          />
                          <input
                            type="text"
                            value={opt}
                            onChange={(e) => handleUpdateOption(qIdx, optIdx, e.target.value)}
                            placeholder={`Choix ${String.fromCharCode(65 + optIdx)}${optIdx < 2 ? ' *' : ' (optionnel)'}`}
                            style={{
                              flex: 1,
                              border: 'none',
                              background: 'transparent',
                              fontSize: '13px',
                              outline: 'none',
                            }}
                          />
                        </div>
                      );
                    })}
                  </div>

                  <input
                    type="text"
                    value={q.explication || ''}
                    onChange={(e) => handleUpdateQuestion(qIdx, { explication: e.target.value })}
                    placeholder="Explication de la bonne réponse (optionnel, affichée lors de la correction)"
                    style={{
                      width: '100%',
                      padding: '8px 12px',
                      borderRadius: '8px',
                      border: '1px dashed #cbd5e1',
                      fontSize: '12px',
                      color: '#475569',
                      boxSizing: 'border-box',
                    }}
                  />
                </div>
              ))}
            </div>

            {/* Footer */}
            <div
              style={{
                padding: '14px 24px',
                borderTop: '1px solid #e2e8f0',
                background: '#f8fafc',
                display: 'flex',
                justifyContent: 'space-between',
                alignItems: 'center',
                flexWrap: 'wrap',
                gap: '10px',
              }}
            >
              <span style={{ fontSize: '13px', color: '#475569' }}>
                Total : <strong>{studioQuestions.length} question(s)</strong>
              </span>

              <div style={{ display: 'flex', gap: '10px', alignItems: 'center', flexWrap: 'wrap' }}>
                <button
                  type="button"
                  onClick={() => setStudioOpen(false)}
                  style={{
                    padding: '9px 16px',
                    borderRadius: '8px',
                    border: '1px solid #cbd5e1',
                    background: '#ffffff',
                    color: '#475569',
                    fontWeight: 600,
                    cursor: 'pointer',
                    fontSize: '13px',
                  }}
                >
                  Annuler
                </button>

                <button
                  type="button"
                  disabled={savingStudioTest || studioQuestions.length === 0}
                  onClick={() => handleSaveStudioTest(false)}
                  style={{
                    padding: '9px 16px',
                    borderRadius: '8px',
                    border: '1px solid #cbd5e1',
                    background: '#f1f5f9',
                    color: '#1e293b',
                    fontWeight: 700,
                    cursor: savingStudioTest || studioQuestions.length === 0 ? 'not-allowed' : 'pointer',
                    fontSize: '13px',
                  }}
                >
                  💾 Enregistrer Brouillon
                </button>

                <button
                  type="button"
                  disabled={savingStudioTest || studioQuestions.length === 0}
                  onClick={() => handleSaveStudioTest(true)}
                  style={{
                    padding: '9px 22px',
                    borderRadius: '8px',
                    border: 'none',
                    background: 'linear-gradient(135deg, #10b981, #059669)',
                    color: '#ffffff',
                    fontWeight: 800,
                    cursor: savingStudioTest || studioQuestions.length === 0 ? 'not-allowed' : 'pointer',
                    fontSize: '13px',
                  }}
                >
                  {savingStudioTest ? 'Enregistrement...' : '🚀 Publier le Test'}
                </button>
              </div>
            </div>
          </div>
        </div>
      )}
      {/* ========================================================================= */}
      {/* MODAL : DÉTAILS DES RÉPONSES DU CANDIDAT AU TEST */}
      {/* ========================================================================= */}
      {selectedPassageDetail && (
        <div
          style={{
            position: 'fixed',
            inset: 0,
            background: 'rgba(15, 23, 42, 0.75)',
            backdropFilter: 'blur(8px)',
            display: 'flex',
            alignItems: 'center',
            justifyContent: 'center',
            zIndex: 99999,
            padding: '20px',
          }}
          onClick={() => setSelectedPassageDetail(null)}
        >
          <div
            style={{
              background: '#ffffff',
              borderRadius: '20px',
              maxWidth: '820px',
              width: '100%',
              maxHeight: '90vh',
              display: 'flex',
              flexDirection: 'column',
              boxShadow: '0 25px 60px -15px rgba(0, 0, 0, 0.35)',
              border: '1px solid #e2e8f0',
              overflow: 'hidden',
            }}
            onClick={(e) => e.stopPropagation()}
          >
            {/* Header du Modal Réponses */}
            <div
              style={{
                padding: '20px 24px',
                borderBottom: '1px solid #e2e8f0',
                display: 'flex',
                justifyContent: 'space-between',
                alignItems: 'flex-start',
                background: '#f8fafc',
              }}
            >
              <div>
                <span style={{ fontSize: '12px', fontWeight: 700, color: '#4f46e5', textTransform: 'uppercase' }}>
                  📊 Feuille de Réponses Candidat
                </span>
                <h3 style={{ margin: '4px 0 0', fontSize: '20px', fontWeight: 800, color: '#0f172a' }}>
                  {selectedPassageDetail.candidatNom}
                </h3>
                <p style={{ margin: '3px 0 0', fontSize: '13px', color: '#64748b' }}>
                  {selectedPassageDetail.candidatEmail} · Test : <strong>{selectedPassageDetail.testTitre}</strong>
                </p>
              </div>

              <div style={{ display: 'flex', alignItems: 'center', gap: '14px' }}>
                <div style={{ textAlign: 'right' }}>
                  <div style={{ fontSize: '20px', fontWeight: 900, color: selectedPassageDetail.reussi ? '#059669' : '#dc2626' }}>
                    {selectedPassageDetail.score}%
                  </div>
                  <span
                    style={{
                      padding: '3px 8px',
                      borderRadius: '12px',
                      fontSize: '11px',
                      fontWeight: 700,
                      background: selectedPassageDetail.reussi ? '#dcfce7' : '#fee2e2',
                      color: selectedPassageDetail.reussi ? '#15803d' : '#b91c1c',
                    }}
                  >
                    {selectedPassageDetail.reussi ? '✓ TEST VALIDÉ' : '✗ NON VALIDÉ'}
                  </span>
                </div>

                <button
                  type="button"
                  onClick={() => setSelectedPassageDetail(null)}
                  style={{
                    background: '#e2e8f0',
                    border: 'none',
                    borderRadius: '50%',
                    width: '32px',
                    height: '32px',
                    display: 'flex',
                    alignItems: 'center',
                    justifyContent: 'center',
                    cursor: 'pointer',
                    fontSize: '16px',
                    color: '#475569',
                  }}
                >
                  ✕
                </button>
              </div>
            </div>

            {/* Liste Détaillée des Questions et Réponses */}
            <div style={{ flex: 1, overflowY: 'auto', padding: '24px', display: 'flex', flexDirection: 'column', gap: '20px' }}>
              <div style={{ display: 'flex', gap: '16px', padding: '12px 16px', background: '#f8fafc', borderRadius: '12px', fontSize: '13px', color: '#475569' }}>
                <div>Bonnes réponses : <strong>{selectedPassageDetail.bonnesReponses} / {selectedPassageDetail.totalQuestions}</strong></div>
                <div>•</div>
                <div>Date : <strong>{new Date(selectedPassageDetail.datePassage).toLocaleString('fr-FR')}</strong></div>
              </div>

              {selectedPassageDetail.details.map((item, idx) => (
                <div
                  key={idx}
                  style={{
                    border: `1px solid ${item.estCorrect ? '#86efac' : '#fca5a5'}`,
                    borderRadius: '14px',
                    padding: '18px',
                    background: item.estCorrect ? '#f0fdf4' : '#fff',
                  }}
                >
                  <div style={{ display: 'flex', justifyContent: 'space-between', alignItems: 'center', marginBottom: '10px' }}>
                    <span style={{ fontSize: '13px', fontWeight: 800, color: '#0f172a' }}>
                      Question {item.index + 1}
                    </span>
                    <span
                      style={{
                        padding: '4px 10px',
                        borderRadius: '20px',
                        fontSize: '12px',
                        fontWeight: 700,
                        background: item.estCorrect ? '#dcfce7' : '#fee2e2',
                        color: item.estCorrect ? '#15803d' : '#b91c1c',
                      }}
                    >
                      {item.estCorrect ? '✓ Réponse Correcte (+1 pt)' : '✗ Réponse Incorrecte (0 pt)'}
                    </span>
                  </div>

                  <p style={{ margin: '0 0 14px', fontSize: '14px', fontWeight: 600, color: '#1e293b' }}>
                    {item.question}
                  </p>

                  {/* Choix QCM avec mise en évidence du choix candidat vs bonne réponse */}
                  <div style={{ display: 'flex', flexDirection: 'column', gap: '8px' }}>
                    {item.options.map((opt, optIdx) => {
                      const wasChosen = item.choixCandidat === optIdx;
                      const isCorrect = item.bonneReponse === optIdx;
                      const letters = ['A', 'B', 'C', 'D'];

                      let bg = '#f8fafc';
                      let border = '#e2e8f0';
                      let label = '';
                      let labelColor = '#64748b';

                      if (wasChosen && isCorrect) {
                        bg = '#dcfce7';
                        border = '#16a34a';
                        label = '✓ Choisi par le candidat (Bonne réponse)';
                        labelColor = '#15803d';
                      } else if (wasChosen && !isCorrect) {
                        bg = '#fee2e2';
                        border = '#dc2626';
                        label = '✗ Choisi par le candidat (Faux)';
                        labelColor = '#b91c1c';
                      } else if (isCorrect) {
                        bg = '#f0fdf4';
                        border = '#22c55e';
                        label = '★ Bonne réponse attendue';
                        labelColor = '#166534';
                      }

                      return (
                        <div
                          key={optIdx}
                          style={{
                            padding: '10px 14px',
                            borderRadius: '8px',
                            border: `1.5px solid ${border}`,
                            background: bg,
                            display: 'flex',
                            justifyContent: 'space-between',
                            alignItems: 'center',
                            fontSize: '13px',
                          }}
                        >
                          <div>
                            <strong style={{ marginRight: '6px' }}>{letters[optIdx]}.</strong>
                            {opt}
                          </div>
                          {label && (
                            <span style={{ fontSize: '11px', fontWeight: 700, color: labelColor }}>
                              {label}
                            </span>
                          )}
                        </div>
                      );
                    })}
                  </div>

                  {item.explication && (
                    <div style={{ marginTop: '12px', padding: '10px 12px', background: '#f8fafc', borderRadius: '8px', fontSize: '12px', color: '#475569', borderLeft: '3px solid #6366f1' }}>
                      <strong>💡 Note explicative :</strong> {item.explication}
                    </div>
                  )}
                </div>
              ))}
            </div>

            {/* Footer Modal Réponses */}
            <div style={{ padding: '14px 24px', borderTop: '1px solid #e2e8f0', background: '#f8fafc', textAlign: 'right' }}>
              <button
                type="button"
                onClick={() => setSelectedPassageDetail(null)}
                style={{
                  padding: '8px 20px',
                  borderRadius: '8px',
                  border: '1px solid #cbd5e1',
                  background: '#ffffff',
                  color: '#475569',
                  fontWeight: 600,
                  cursor: 'pointer',
                  fontSize: '13px',
                }}
              >
                Fermer
              </button>
            </div>
          </div>
        </div>
      )}
    </DashboardLayout>
  );
};
