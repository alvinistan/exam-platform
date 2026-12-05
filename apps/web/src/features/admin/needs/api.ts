import { useQuery } from '@tanstack/react-query';
import { apiFetch } from '@/lib/api/client';

/** contracts/openapi/assessment-service.yaml → getTopicNeeds (AI extension Phase 11). Counts only, no student data. */
export type NeedKind = 'NO_QUESTIONS' | 'WEAK_TOPIC' | 'LOW_SUPPLY';
export type NeedDifficulty = 'SIMPLE' | 'MEDIUM' | 'HARD' | 'MIXED';

export interface Need {
  kind: NeedKind;
  difficulty: NeedDifficulty;
  count: number;
  studentsAffected: number;
  why: string;
}

export interface TopicNeed {
  topicId: string;
  title: string;
  subjectId: string | null;
  subjectTitle: string | null;
  students: {
    active: number;
    withEvidence: number;
    atEasy: number;
    atMedium: number;
    atHard: number;
    needsWork: number;
    strong: number;
    answered: number;
    correct: number;
  };
  supply: { simple: number; medium: number; hard: number };
  needs: Need[];
  priority: number;
}

export interface TopicNeedsReport {
  examId: string;
  examTitle: string;
  generatedAt: string;
  activeStudents: number;
  truncated: boolean;
  rules: {
    minStudents: number;
    weakSharePct: number;
    weakPct: number;
    minEvidence: number;
    targetPerDifficulty: number;
    activeDays: number;
  };
  topics: TopicNeed[];
}

export const NEED_LABEL: Record<NeedKind, string> = {
  NO_QUESTIONS: 'No questions',
  WEAK_TOPIC: 'Students struggle',
  LOW_SUPPLY: 'Too few questions',
};

export const DIFFICULTY_LABEL: Record<NeedDifficulty, string> = {
  SIMPLE: 'Easy',
  MEDIUM: 'Medium',
  HARD: 'Hard',
  MIXED: 'mixed',
};

export const useTopicNeeds = (examId: string) =>
  useQuery({
    queryKey: ['admin', 'topic-needs', examId] as const,
    queryFn: ({ signal }) => apiFetch<TopicNeedsReport>(`/admin/progress/exams/${examId}/topic-needs`, { signal }),
    enabled: examId !== '',
  });
