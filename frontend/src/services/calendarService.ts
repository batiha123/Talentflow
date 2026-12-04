import { Entretien } from '../types';

export type InterviewMode = 'video' | 'onsite' | 'phone';

export function getInterviewMode(typeEntretien?: string): InterviewMode {
  const lower = (typeEntretien || '').toLowerCase();
  if (lower.includes('présentiel') || lower.includes('presentiel') || lower.includes('site') || lower.includes('bureau')) {
    return 'onsite';
  }
  if (lower.includes('téléphon') || lower.includes('telephon') || lower.includes('phone') || lower.includes('appel')) {
    return 'phone';
  }
  return 'video';
}

export function isHttpUrl(val?: string | null): boolean {
  if (!val) return false;
  const trimmed = val.trim();
  return /^https?:\/\/.+/i.test(trimmed);
}

export function generateFreeMeetingUrl(offerTitle?: string): string {
  const slug = (offerTitle || 'Entretien')
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .replace(/[^a-zA-Z0-9]+/g, '')
    .slice(0, 18);
  const rand = Math.random().toString(36).slice(2, 8).toUpperCase();
  return `https://meet.ffmuc.net/TalentFlow-${slug || 'Meeting'}-${rand}`;
}

export function getGoogleMapsUrl(address: string): string {
  return `https://www.google.com/maps/search/?api=1&query=${encodeURIComponent(address.trim())}`;
}

function formatIcsUtc(date: Date): string {
  const pad = (n: number) => String(n).padStart(2, '0');
  return (
    date.getUTCFullYear() +
    pad(date.getUTCMonth() + 1) +
    pad(date.getUTCDate()) +
    'T' +
    pad(date.getUTCHours()) +
    pad(date.getUTCMinutes()) +
    pad(date.getUTCSeconds()) +
    'Z'
  );
}

function escapeIcs(text: string): string {
  return text
    .replace(/\\/g, '\\\\')
    .replace(/;/g, '\\;')
    .replace(/,/g, '\\,')
    .replace(/\r?\n/g, '\\n');
}

export function downloadInterviewIcs(ent: Entretien, durationMinutes = 45): void {
  const start = new Date(ent.dateEntretien);
  if (isNaN(start.getTime())) return;
  const end = new Date(start.getTime() + durationMinutes * 60 * 1000);
  const now = new Date();

  const summary = `Entretien TalentFlow — ${ent.offreTitre || 'Recrutement'} (${ent.nomEntreprise || ''})`.trim();
  const location = ent.lienOuLieu || ent.typeEntretien || 'TalentFlow';
  const descParts = [
    `Poste : ${ent.offreTitre || ''}`,
    `Entreprise : ${ent.nomEntreprise || ''}`,
    `Candidat : ${ent.candidatNom || ''}`,
    `Modalité : ${ent.typeEntretien || 'Entretien'}`,
    ent.lienOuLieu ? `Lieu / Lien : ${ent.lienOuLieu}` : '',
    ent.commentaire ? `Instructions : ${ent.commentaire}` : '',
  ].filter(Boolean);

  const ics = [
    'BEGIN:VCALENDAR',
    'VERSION:2.0',
    'PRODID:-//TalentFlow//Entretiens//FR',
    'CALSCALE:GREGORIAN',
    'METHOD:PUBLISH',
    'BEGIN:VEVENT',
    `UID:talentflow-entretien-${ent.id}@talentflow.app`,
    `DTSTAMP:${formatIcsUtc(now)}`,
    `DTSTART:${formatIcsUtc(start)}`,
    `DTEND:${formatIcsUtc(end)}`,
    `SUMMARY:${escapeIcs(summary)}`,
    `LOCATION:${escapeIcs(location)}`,
    `DESCRIPTION:${escapeIcs(descParts.join('\n'))}`,
    'END:VEVENT',
    'END:VCALENDAR',
  ].join('\r\n');

  const blob = new Blob([ics], { type: 'text/calendar;charset=utf-8' });
  const url = URL.createObjectURL(blob);
  const a = document.createElement('a');
  a.href = url;
  a.download = `entretien-${ent.id}.ics`;
  document.body.appendChild(a);
  a.click();
  document.body.removeChild(a);
  URL.revokeObjectURL(url);
}
