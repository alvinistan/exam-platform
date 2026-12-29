import type { PageSection } from './api';

/**
 * How students see a lesson page's sections: in three groups, under everyday names. Display only: keys, addresses,
 * order inside a group and the administrator's settings stay as they are. A section an administrator renamed keeps that
 * name, and one they added goes under "More".
 */
const RESOURCES: Record<string, { stored: string; name: string; group: string; intro?: string }> = {
  learn: { stored: 'Learn', name: 'Concept Notes', group: 'Learn' },
  'image-challenge': {
    stored: 'Image Challenge',
    name: 'Visual Learning',
    group: 'Learn',
    intro: 'Study each picture with its labels and caption, then try any question under it.',
  },
  'calculation-master': { stored: 'Calculation Master', name: 'Worked Calculations', group: 'Learn' },
  'practical-master': { stored: 'Practical Master', name: 'Practical Skills', group: 'Learn' },
  'memory-booster': {
    stored: 'Memory Booster',
    name: 'Memory Boosters',
    group: 'Revise',
    intro: 'Short summaries and memory aids for revision. To test yourself, use Recall Check where it is available.',
  },
  'dont-confuse': { stored: 'Don’t Confuse', name: 'Common Confusions', group: 'Revise' },
  'active-recall': {
    stored: 'Active Recall',
    name: 'Recall Check',
    group: 'Revise',
    intro: 'Answer from memory first, then show the answer and compare.',
  },
  'exam-practice': { stored: 'Exam Practice', name: 'Exam-style Practice', group: 'Practise' },
  'mistake-revision': { stored: 'Mistake Revision', name: 'Common Mistakes', group: 'Practise' },
};

const GROUPS = ['Learn', 'Revise', 'Practise', 'More'];
const plain = (name: string) => name.trim().toLowerCase().replace(/['’]/g, '’');

export function resourceName(section: { key: string; name: string }): string {
  const known = RESOURCES[section.key];
  return known && plain(known.stored) === plain(section.name) ? known.name : section.name;
}

export const resourceIntro = (key: string) => RESOURCES[key]?.intro;

/** The sections by group, in the groups' order; empty groups are left out. */
export function grouped<T extends { key: string }>(sections: T[]): { group: string; sections: T[] }[] {
  return GROUPS.map((group) => ({
    group,
    sections: sections.filter((s) => (RESOURCES[s.key]?.group ?? 'More') === group),
  })).filter((g) => g.sections.length > 0);
}

const filled = (s: PageSection) => s.topics.length > 0;

/** Where a page opens: the section asked for, else the chapter's choice, else Concept Notes, else the first with content. */
export function firstResource(sections: PageSection[], ...wanted: (string | null | undefined)[]): PageSection | undefined {
  const asked = sections.find((s) => s.id === wanted[0]);
  if (asked) return asked;
  const chosen = sections.find((s) => wanted.includes(s.id) && filled(s));
  return chosen ?? sections.find((s) => s.key === 'learn' && filled(s)) ?? sections.find(filled) ?? sections[0];
}
