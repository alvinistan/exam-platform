import { useQuery } from '@tanstack/react-query';
import { apiFetch } from '@/lib/api/client';
import type { AiModel } from '@/features/admin/ai/api';
import type { Extraction } from '@/features/admin/papers/api';
import type { WritingRequest } from '@/features/admin/writing/api';
import type { MaterialType } from '@/features/admin/library/api';

/** contracts/openapi/knowledge-service.yaml → Admin exam categories. The category itself comes from the catalogue. */
export interface CategorySettings {
  categoryId: string;
  generationModelId: string | null;
  validationModelId: string | null;
  allowSameProvider: boolean;
  writerInstructions: string | null;
  checkerInstructions: string | null;
  guidance: string | null;
  /** 0 until saved the first time. */
  version: number;
  updatedAt: string | null;
}

export interface Effective {
  model: AiModel | null;
  fromCategory: boolean;
}

export interface CategoryCounts {
  curricula: number;
  books: number;
  papers: number;
  images: number;
  otherMaterials: number;
  approvedMaterials: number;
  paperReadings: number;
  writingRequests: number;
  drafts: number;
}

export interface CategoryOverview {
  settings: CategorySettings;
  generation: Effective;
  validation: Effective;
  counts: CategoryCounts;
}

export interface SettingsInput {
  generationModelId: string | null;
  validationModelId: string | null;
  allowSameProvider: boolean;
  writerInstructions: string | null;
  checkerInstructions: string | null;
  guidance: string | null;
}

/** Which material types each section of a category shows. */
export const BOOK_TYPES: readonly MaterialType[] = ['TEXTBOOK', 'NOTES', 'SYLLABUS'];
export const PAPER_TYPES: readonly MaterialType[] = ['PAST_PAPER', 'MODEL_PAPER', 'MARK_SCHEME'];
export const IMAGE_TYPES: readonly MaterialType[] = ['IMAGE'];

export const categoryKeys = {
  all: ['admin', 'category'] as const,
  overview: (id: string) => [...categoryKeys.all, id, 'overview'] as const,
  papers: (id: string) => [...categoryKeys.all, id, 'papers'] as const,
  writing: (id: string) => [...categoryKeys.all, id, 'writing'] as const,
};

export const useCategoryOverview = (id: string) =>
  useQuery({
    queryKey: categoryKeys.overview(id),
    queryFn: ({ signal }) => apiFetch<CategoryOverview>(`/admin/ai/categories/${id}`, { signal }),
  });

export const useCategoryPapers = (id: string) =>
  useQuery({
    queryKey: categoryKeys.papers(id),
    queryFn: ({ signal }) => apiFetch<Extraction[]>('/admin/ai/papers', { signal, query: { categoryId: id } }),
  });

export const useCategoryWriting = (id: string) =>
  useQuery({
    queryKey: categoryKeys.writing(id),
    queryFn: ({ signal }) => apiFetch<WritingRequest[]>('/admin/ai/generation', { signal, query: { categoryId: id } }),
  });

export const saveSettings = (id: string, version: number, input: SettingsInput) =>
  apiFetch<CategoryOverview>(`/admin/ai/categories/${id}/settings`, {
    method: 'PUT',
    json: input,
    headers: { 'If-Match': `"${version}"` },
  });
