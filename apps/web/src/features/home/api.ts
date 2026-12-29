import { useQuery } from '@tanstack/react-query';
import { useAppearance } from '@/features/appearance/api';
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

/** The number of students is shown from here upwards. */
export const STUDENTS_FROM = 67;

/** Everyone taught: students with an account, and those from before the site (Admin → Appearance). Null: too few to show. */
export function useStudentTotal(): number | null {
  const { earlierStudents } = useAppearance();
  const accounts = useQuery({
    queryKey: ['student-total'],
    queryFn: () => apiFetch<{ students: number }>('/users/total'),
    staleTime: 60_000,
    retry: 1,
  }).data?.students;
  if (accounts === undefined) return null;
  const total = accounts + earlierStudents;
  return total >= STUDENTS_FROM ? total : null;
}
