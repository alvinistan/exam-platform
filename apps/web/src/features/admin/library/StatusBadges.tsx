import { Badge } from '@/components/ui';
import type { Approval, Processing } from './api';

const processing: Record<Processing, { label: string; tone: 'neutral' | 'warning' | 'free' | 'danger' | 'primary' }> = {
  UPLOADED: { label: 'Not read yet', tone: 'neutral' },
  QUEUED: { label: 'Waiting to be read', tone: 'warning' },
  PROCESSING: { label: 'Being read', tone: 'primary' },
  COMPLETED: { label: 'Read', tone: 'free' },
  FAILED: { label: 'Reading failed', tone: 'danger' },
};

/** Whether the document's text and structure have been read (document processing, Phase 4). */
export function ProcessingBadge({ status }: { status: Processing }) {
  const p = processing[status];
  return <Badge tone={p.tone}>{p.label}</Badge>;
}

const approval: Record<Approval, { label: string; tone: 'neutral' | 'free' | 'danger' }> = {
  PENDING: { label: 'Not approved', tone: 'neutral' },
  APPROVED: { label: 'Approved', tone: 'free' },
  REJECTED: { label: 'Rejected', tone: 'danger' },
};

/** Only approved material may be used to write official questions. */
export function ApprovalBadge({ status }: { status: Approval }) {
  const a = approval[status];
  return <Badge tone={a.tone}>{a.label}</Badge>;
}

const section: Record<
  'PROPOSED' | 'APPROVED' | 'REJECTED' | 'MERGED',
  { label: string; tone: 'warning' | 'free' | 'danger' | 'neutral' }
> = {
  PROPOSED: { label: 'To review', tone: 'warning' },
  APPROVED: { label: 'Approved', tone: 'free' },
  REJECTED: { label: 'Rejected', tone: 'danger' },
  MERGED: { label: 'Merged', tone: 'neutral' },
};

/** A chapter, topic or subtopic's review state. */
export function SectionBadge({ status }: { status: keyof typeof section }) {
  const s = section[status];
  return <Badge tone={s.tone}>{s.label}</Badge>;
}
