import { createContext } from 'react';
import type { Media } from './studioApi';

/** What node views need from the page: the signed links of the media in use, and a way to edit an atom node. */
export interface LessonNodeContext {
  media: Record<string, Media>;
  /** Absent in read-only views. */
  edit?: (type: 'image' | 'equation' | 'question' | 'download', pos: number, attrs: Record<string, unknown>) => void;
}

export const LessonNodes = createContext<LessonNodeContext>({ media: {} });

export type CalloutTone = 'info' | 'tip' | 'warning' | 'misconception';

export const CALLOUT_NAMES: Record<CalloutTone, string> = {
  info: 'Information',
  tip: 'Tip',
  warning: 'Warning',
  misconception: 'Common misconception',
};

export interface QuestionAttrs {
  kind: 'MCQ' | 'SHORT';
  prompt: string;
  options: { text: string; correct: boolean }[];
  answer: string | null;
  hint: string | null;
  feedback: string | null;
}

/** KaTeX HTML for an equation, or empty when the LaTeX doesn't typeset. */
export function equationHtml(latex: string, render: (latex: string, display: boolean) => string): string {
  try {
    return render(latex, true);
  } catch {
    return '';
  }
}
