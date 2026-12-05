import { useQuery } from '@tanstack/react-query';
import { apiFetch } from '@/lib/api/client';

/** contracts/openapi/content-service.yaml → Section. */
export interface Section {
  id: string;
  /** Fixed once created; names the section's prompts. */
  key: string;
  name: string;
  description: string | null;
  iconKey: string;
  position: number;
  enabled: boolean;
  studentVisible: boolean;
  contentTypes: string[];
  topics: number;
  version: number;
}

export interface Option {
  key: string;
  label: string;
}

export interface CategorySections {
  categoryId: string;
  sections: Section[];
  /** Keys of the default sections the category doesn't have. */
  missingDefaults: string[];
  blockTypes: Option[];
  icons: string[];
}

export interface SectionInput {
  key?: string | null;
  name: string;
  description: string | null;
  iconKey: string;
  enabled: boolean;
  studentVisible: boolean;
  contentTypes: string[];
  version?: number;
}

export interface Values {
  enabled: boolean | null;
  name: string | null;
  position: number | null;
}

/** A section as one tree item sees it. */
export interface ItemSection {
  sectionId: string;
  key: string;
  categoryName: string;
  iconKey: string;
  categoryEnabled: boolean;
  studentVisible: boolean;
  inherited: { enabled: boolean; name: string; position: number };
  /** The nearest item above with an override for this section. */
  inheritedFrom: string | null;
  own: Values | null;
  effective: { enabled: boolean; name: string; position: number };
}

export interface ItemSections {
  nodeId: string;
  categoryId: string;
  title: string;
  depth: number;
  holdsSections: boolean;
  sections: ItemSection[];
}

export interface OverrideInput {
  sectionId: string;
  enabled: boolean | null;
  name: string | null;
  position: number | null;
}

export interface Topic {
  id: string;
  sectionId: string;
  title: string;
  description: string | null;
  position: number;
  enabled: boolean;
  studentVisible: boolean;
  version: number;
}

export interface ItemTopics {
  nodeId: string;
  categoryId: string;
  title: string;
  sections: { section: ItemSection; topics: Topic[] }[];
}

export interface TopicInput {
  sectionId?: string;
  title: string;
  description: string | null;
  enabled: boolean;
  studentVisible: boolean;
  version?: number;
}

export const sectionKeys = {
  all: ['admin', 'learning', 'sections'] as const,
  category: (categoryId: string) => [...sectionKeys.all, 'category', categoryId] as const,
  item: (nodeId: string) => [...sectionKeys.all, 'item', nodeId] as const,
  topics: (nodeId: string) => [...sectionKeys.all, 'topics', nodeId] as const,
};

export function useCategorySections(categoryId: string) {
  return useQuery({
    queryKey: sectionKeys.category(categoryId),
    queryFn: ({ signal }) => apiFetch<CategorySections>(`/admin/lessons/categories/${categoryId}/sections`, { signal }),
  });
}

export function useItemSections(nodeId: string) {
  return useQuery({
    queryKey: sectionKeys.item(nodeId),
    queryFn: ({ signal }) => apiFetch<ItemSections>(`/admin/lessons/nodes/${nodeId}/sections`, { signal }),
  });
}

export function useItemTopics(nodeId: string) {
  return useQuery({
    queryKey: sectionKeys.topics(nodeId),
    queryFn: ({ signal }) => apiFetch<ItemTopics>(`/admin/lessons/nodes/${nodeId}/topics`, { signal }),
  });
}

export const createSection = (categoryId: string, input: SectionInput) =>
  apiFetch<Section>(`/admin/lessons/categories/${categoryId}/sections`, { method: 'POST', json: input });

export const updateSection = (sectionId: string, input: SectionInput) =>
  apiFetch<Section>(`/admin/lessons/sections/${sectionId}`, { method: 'PUT', json: input });

export const deleteSection = (sectionId: string) =>
  apiFetch<undefined>(`/admin/lessons/sections/${sectionId}`, { method: 'DELETE' });

export const reorderSections = (categoryId: string, sectionIds: string[]) =>
  apiFetch<CategorySections>(`/admin/lessons/categories/${categoryId}/sections/order`, {
    method: 'PUT',
    json: { sectionIds },
  });

export const addDefaultSections = (categoryId: string) =>
  apiFetch<CategorySections>(`/admin/lessons/categories/${categoryId}/sections/defaults`, { method: 'POST' });

export const saveOverrides = (nodeId: string, overrides: OverrideInput[]) =>
  apiFetch<ItemSections>(`/admin/lessons/nodes/${nodeId}/section-overrides`, { method: 'PUT', json: { overrides } });

export const createTopic = (nodeId: string, input: TopicInput) =>
  apiFetch<Topic>(`/admin/lessons/nodes/${nodeId}/topics`, { method: 'POST', json: input });

export const updateTopic = (topicId: string, input: TopicInput) =>
  apiFetch<Topic>(`/admin/lessons/topics/${topicId}`, { method: 'PUT', json: input });

export const moveTopic = (topicId: string, position: number) =>
  apiFetch<Topic>(`/admin/lessons/topics/${topicId}/move`, { method: 'POST', json: { position } });

export const deleteTopic = (topicId: string) => apiFetch<undefined>(`/admin/lessons/topics/${topicId}`, { method: 'DELETE' });

export const copyTopics = (nodeId: string, targetIds: string[]) =>
  apiFetch<{ items: number; created: number; skipped: number }>(`/admin/lessons/nodes/${nodeId}/topics/copy`, {
    method: 'POST',
    json: { targetIds },
  });
