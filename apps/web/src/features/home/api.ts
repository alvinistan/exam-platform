import { useQuery } from '@tanstack/react-query';
import { apiFetch } from '@/lib/api/client';

/** contracts/openapi/catalog-service.yaml → SiteReview: real words, confirmed by an administrator. */
export interface SiteReview {
  id: string;
  name: string;
  about: string;
  body: string;
  rating: number | null;
}

export const siteReviewsKey = ['site-reviews'];

export function useSiteReviews() {
  return useQuery({ queryKey: siteReviewsKey, queryFn: () => apiFetch<SiteReview[]>('/reviews'), staleTime: 5 * 60_000, retry: 1 });
}

/** Where the number of students starts being shown; the server says nothing below it. */
export const STUDENTS_FROM = 67;

/** Students with an account: the real number, or null while there are fewer than the starting value. */
export function useStudentTotal() {
  return useQuery({
    queryKey: ['student-total'],
    queryFn: () => apiFetch<{ students: number | null }>('/users/total'),
    staleTime: 60_000,
    retry: 1,
  });
}
