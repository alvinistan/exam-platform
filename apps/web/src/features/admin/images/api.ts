import { useQuery } from '@tanstack/react-query';
import { apiFetch } from '@/lib/api/client';
import { fetchAdminBlob } from '@/features/admin/library/api';

/** contracts/openapi/knowledge-service.yaml → Admin image labels (AI extension Phase 12). */
export interface Marker {
  letter: string;
  /** Share of the width, 0 to 1. */
  x: number;
  /** Share of the height, 0 to 1. */
  y: number;
  text: string | null;
}

export interface RevisionSummary {
  revisionNo: number;
  markerCount: number;
  namedCount: number;
  note: string | null;
  createdBy: string;
  createdAt: string;
}

export interface Labels {
  materialId: string;
  title: string;
  versionNo: number;
  width: number;
  height: number;
  annotationId: string | null;
  version: number;
  revision: number;
  markers: Marker[];
  altText: string;
  approvedRevision: number | null;
  approvedBy: string | null;
  approvedAt: string | null;
  questionBlocker: string | null;
  revisions: RevisionSummary[];
}

export type LabelKind = 'WHICH_LETTER' | 'WHAT_PART';

export interface LabelQuestion {
  id: string;
  kind: LabelKind;
  letter: string;
  question: string;
  options: string[];
  correct: string;
  explanation: string;
  keyPoints: string[];
  difficulty: 'SIMPLE' | 'MEDIUM';
}

export interface LabelSendResult {
  sent: number;
  already: number;
  skipped: { letter: string; kind: LabelKind; reason: string }[];
  stoppedBecause: string | null;
}

export const KIND_LABEL: Record<LabelKind, string> = {
  WHICH_LETTER: 'Which letter shows …? (Easy)',
  WHAT_PART: 'What is the part labelled …? (Medium)',
};

export const labelKeys = {
  all: ['admin', 'image-labels'] as const,
  one: (materialId: string) => [...labelKeys.all, materialId] as const,
  questions: (materialId: string, revision: number) => [...labelKeys.all, materialId, 'questions', revision] as const,
};

const base = (materialId: string) => `/admin/ai/images/${materialId}/labels`;

export const useLabels = (materialId: string) =>
  useQuery({ queryKey: labelKeys.one(materialId), queryFn: ({ signal }) => apiFetch<Labels>(base(materialId), { signal }) });

export const saveLabels = (
  materialId: string,
  version: number,
  body: { markers: Marker[]; altText: string | null; note: string | null },
) => apiFetch<Labels>(base(materialId), { method: 'PUT', json: body, headers: { 'If-Match': String(version) } });

export const approveLabels = (materialId: string, version: number, revision: number) =>
  apiFetch<Labels>(`${base(materialId)}/approve`, {
    method: 'POST',
    json: { revision },
    headers: { 'If-Match': String(version) },
  });

export const fetchLabelPicture = (materialId: string, revision: number, names: boolean) =>
  fetchAdminBlob(`/api${base(materialId)}/${revision}/picture.png?names=${String(names)}`);

export const useLabelQuestions = (materialId: string, revision: number | null) =>
  useQuery({
    queryKey: labelKeys.questions(materialId, revision ?? 0),
    queryFn: ({ signal }) => apiFetch<LabelQuestion[]>(`${base(materialId)}/${revision ?? 0}/questions`, { signal }),
    enabled: revision !== null,
  });

export const sendLabelQuestions = (
  materialId: string,
  revision: number,
  body: { topicId: string; bank: 'MAIN' | 'TRIAL'; kinds: LabelKind[] },
) => apiFetch<LabelSendResult>(`${base(materialId)}/${revision}/send`, { method: 'POST', json: body });
