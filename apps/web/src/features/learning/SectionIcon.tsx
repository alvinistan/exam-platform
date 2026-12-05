import {
  BookOpen,
  Brain,
  Calculator,
  ClipboardCheck,
  FileText,
  FlaskConical,
  GraduationCap,
  Image,
  Lightbulb,
  ListChecks,
  MessagesSquare,
  Microscope,
  Pencil,
  Puzzle,
  Repeat,
  RotateCcw,
  Split,
  Star,
  Target,
  Video,
  type LucideIcon,
} from 'lucide-react';

/** The icons a learning section may use; the same keys as content-service's SectionCatalog.ICONS. */
const SECTION_ICONS: Record<string, LucideIcon> = {
  'book-open': BookOpen,
  brain: Brain,
  split: Split,
  image: Image,
  calculator: Calculator,
  'flask-conical': FlaskConical,
  repeat: Repeat,
  'clipboard-check': ClipboardCheck,
  'rotate-ccw': RotateCcw,
  lightbulb: Lightbulb,
  'list-checks': ListChecks,
  target: Target,
  pencil: Pencil,
  star: Star,
  'file-text': FileText,
  'graduation-cap': GraduationCap,
  microscope: Microscope,
  puzzle: Puzzle,
  'messages-square': MessagesSquare,
  video: Video,
};

/** Decorative: the section's name always sits beside it. */
export function SectionIcon({ iconKey, className = 'size-4' }: { iconKey: string; className?: string }) {
  const Icon = SECTION_ICONS[iconKey] ?? BookOpen;
  return <Icon aria-hidden="true" className={className} />;
}
