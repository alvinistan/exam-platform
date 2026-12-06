/** Error codes every service may return (contracts/openapi/common.yaml → Problem.code). */
export type ProblemCode =
  | 'VALIDATION_FAILED'
  | 'NOT_FOUND'
  | 'CONFLICT'
  | 'UNAUTHENTICATED'
  | 'FORBIDDEN'
  | 'ACCOUNT_SUSPENDED'
  | 'SUBSCRIPTION_REQUIRED'
  | 'SUBSCRIPTION_EXPIRED'
  | 'PAYMENT_PENDING'
  | 'FREE_ALLOWANCE_USED'
  | 'MODE_DISABLED'
  | 'GUEST_SESSION_INVALID'
  | 'GUEST_LIMIT_REACHED'
  | 'ATTEMPT_EXPIRED'
  | 'ATTEMPT_FINISHED'
  | 'INSUFFICIENT_QUESTIONS'
  | 'EXAM_UNAVAILABLE'
  | 'SLUG_TAKEN'
  | 'PUBLISH_BLOCKED'
  | 'RATE_LIMITED'
  | 'METHOD_NOT_ALLOWED'
  | 'UNSUPPORTED_MEDIA_TYPE'
  | 'AI_PROVIDER_ERROR'
  | 'SERVICE_UNAVAILABLE'
  | 'INTERNAL_ERROR';

export interface Problem {
  type: string;
  title: string;
  status: number;
  code: ProblemCode | (string & {});
  detail?: string;
  correlationId?: string;
  errors?: { field: string; message: string }[];
  /** With PUBLISH_BLOCKED: every reason an exam can't be (or stay) published. */
  blockers?: string[];
  /** With PUBLISH_BLOCKED: the same reasons, each tagged with the setup step that fixes it. */
  issues?: { step: 'DETAILS' | 'STRUCTURE' | 'QUESTIONS' | 'MODES'; message: string }[];
  /** With VALIDATION_FAILED on a workflow move: what the item still needs. */
  problems?: string[];
  /** With CONFLICT on starting a mock exam: the one already in progress. */
  attemptId?: string;
  /** With VALIDATION_FAILED on saving a lesson draft: where the body breaks the block allowlist. */
  bodyProblems?: { path: string; message: string }[];
  /** With CONFLICT on saving a lesson draft: the draft's edit version now. */
  currentEditVersion?: number;
  /** With VALIDATION_FAILED on sending a lesson for review: the checks it fails. */
  checks?: { level: 'ERROR' | 'WARNING'; code: string; message: string; path: string | null }[];
  /** With PUBLISH_BLOCKED on publishing a lesson: the files that aren't ready. */
  mediaProblems?: { key: string; name: string; reason: string }[];
  /** With SUBSCRIPTION_REQUIRED on a lesson section: why it is locked. */
  reason?: string;
}

/** Thrown by the API client for any non-2xx response, and for network failures (status 0). */
export class ApiError extends Error {
  readonly status: number;
  readonly code: string;
  readonly problem: Problem | undefined;
  readonly correlationId: string | undefined;

  constructor(status: number, code: string, message: string, problem?: Problem, correlationId?: string) {
    super(message);
    this.name = 'ApiError';
    this.status = status;
    this.code = code;
    this.problem = problem;
    this.correlationId = problem?.correlationId ?? correlationId;
  }

  get isNotFound(): boolean {
    return this.status === 404;
  }

  get isNetworkError(): boolean {
    return this.status === 0;
  }

  /** Message for one form field, from the problem's field errors. */
  fieldError(field: string): string | undefined {
    return this.problem?.errors?.find((e) => e.field === field)?.message;
  }
}

export function isProblem(value: unknown): value is Problem {
  if (typeof value !== 'object' || value === null) return false;
  const v = value as Record<string, unknown>;
  return typeof v.status === 'number' && typeof v.code === 'string' && typeof v.title === 'string';
}
