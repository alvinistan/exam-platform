import { useQuery } from '@tanstack/react-query';
import { apiFetch } from '@/lib/api/client';
import { ApiError } from '@/lib/api/problem';

/** contracts/openapi/knowledge-service.yaml → KnowledgePackage. */
export interface KnowledgePackage {
  id: string;
  categoryId: string;
  code: string;
  name: string;
  version: string;
  status: 'ACTIVE' | 'SUPERSEDED';
  chapters: number;
  subtopics: number;
  knowledgeUnits: number;
  importedBy: string;
  importedAt: string;
  activatedAt: string | null;
}

export interface PackageCheck {
  id: string;
  title: string;
  passed: boolean;
  problemCount: number;
  problems: string[];
}

/** What the import checked; returned on success and, with VALIDATION_FAILED, on failure. */
export interface PackageReport {
  passed: boolean;
  version: string | null;
  counts: Record<string, number>;
  checks: PackageCheck[];
}

export interface PackageImported {
  summary: KnowledgePackage;
  /** False when exactly this version was already imported. */
  created: boolean;
  report: PackageReport;
}

export interface PackageSubtopic {
  subtopicId: string;
  title: string;
  knowledgeUnits: number;
}

export interface PackageChapter {
  chapterId: string;
  title: string;
  masterVersion: string;
  subtopics: PackageSubtopic[];
}

export interface PackageDetail {
  summary: KnowledgePackage;
  report: PackageReport;
  chapters: PackageChapter[];
  files: Record<string, number>;
}

export interface KnowledgeUnit {
  knowledgeId: string;
  chapterId: string;
  subtopicId: string;
  conceptTitle: string;
  qualificationLevel: string;
  classification: string;
  approvalStatus: string;
  masterPath: string;
  sourceLine: number;
  learningUnitId: string;
  objectives: string[];
}

export interface KnowledgeLink {
  kind: 'WITHIN_CHAPTER' | 'CROSS_CHAPTER' | 'PREREQUISITE';
  relation: string;
  mandatory: boolean;
  /** OUT: this record points at the other one; IN: the other one points here. */
  direction: 'OUT' | 'IN';
  otherId: string;
  otherTitle: string | null;
  rationale: string | null;
}

export interface KnowledgeRecord {
  packageId: string;
  packageVersion: string;
  unit: KnowledgeUnit;
  /** The line of the approved chapter file the record points at. */
  masterLine: string | null;
  links: KnowledgeLink[];
}

export interface TreeImported {
  created: number;
  retitled: number;
  unchanged: number;
  /** Items made by hand that took an id. */
  linked?: number;
}

export const packageKeys = {
  all: ['admin', 'knowledge-packages'] as const,
  list: (categoryId: string) => [...packageKeys.all, 'list', categoryId] as const,
  detail: (packageId: string) => [...packageKeys.all, 'detail', packageId] as const,
  units: (packageId: string, subtopicId: string) => [...packageKeys.all, 'units', packageId, subtopicId] as const,
  record: (categoryId: string, knowledgeId: string) => [...packageKeys.all, 'record', categoryId, knowledgeId] as const,
};

export function usePackages(categoryId: string) {
  return useQuery({
    queryKey: packageKeys.list(categoryId),
    queryFn: ({ signal }) =>
      apiFetch<KnowledgePackage[]>(`/admin/ai/packages?categoryId=${encodeURIComponent(categoryId)}`, { signal }),
  });
}

export function usePackage(packageId: string | null) {
  return useQuery({
    queryKey: packageKeys.detail(packageId ?? ''),
    queryFn: ({ signal }) => apiFetch<PackageDetail>(`/admin/ai/packages/${packageId}`, { signal }),
    enabled: packageId !== null,
  });
}

export function useSubtopicUnits(packageId: string, subtopicId: string | null) {
  return useQuery({
    queryKey: packageKeys.units(packageId, subtopicId ?? ''),
    queryFn: ({ signal }) =>
      apiFetch<KnowledgeUnit[]>(`/admin/ai/packages/${packageId}/subtopics/${encodeURIComponent(subtopicId ?? '')}/knowledge`, {
        signal,
      }),
    enabled: subtopicId !== null,
  });
}

export function useKnowledgeRecord(categoryId: string, knowledgeId: string | null) {
  return useQuery({
    queryKey: packageKeys.record(categoryId, knowledgeId ?? ''),
    queryFn: ({ signal }) =>
      apiFetch<KnowledgeRecord>(`/admin/ai/categories/${categoryId}/knowledge/${encodeURIComponent(knowledgeId ?? '')}`, {
        signal,
      }),
    enabled: knowledgeId !== null,
  });
}

export function uploadPackage(categoryId: string, code: string, name: string, file: File) {
  const form = new FormData();
  form.append('file', file);
  form.append('categoryId', categoryId);
  form.append('code', code);
  form.append('name', name);
  return apiFetch<PackageImported>('/admin/ai/packages', { method: 'POST', form });
}

export const activatePackage = (packageId: string) =>
  apiFetch<KnowledgePackage>(`/admin/ai/packages/${packageId}/activate`, { method: 'POST' });

export const importPackageTree = (packageId: string, parentNodeId: string | null) =>
  apiFetch<TreeImported>(`/admin/ai/packages/${packageId}/tree-import`, { method: 'POST', json: { parentNodeId } });

/** The check report sent with a failed import, if the error carries one. */
export function failedReport(error: unknown): PackageReport | null {
  if (!(error instanceof ApiError)) return null;
  const report = (error.problem as { report?: PackageReport } | undefined)?.report;
  return report && Array.isArray(report.checks) ? report : null;
}
