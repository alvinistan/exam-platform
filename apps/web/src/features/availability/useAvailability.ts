import { usePlans } from '@/features/billing/api';
import { useExams } from '@/features/exams/api';
import { useLearningCategories } from '@/features/learning/api';

/**
 * What a visitor can really open right now, read from the same public APIs as the pages themselves. Anything still
 * loading or failing counts as not available, so no link promises something that may not be there.
 */
export function useAvailability() {
  const learning = useLearningCategories();
  const exams = useExams({ size: 10 });
  return {
    pending: learning.isPending || exams.isPending,
    courses: (learning.data?.length ?? 0) > 0,
    exams: (exams.data?.page.totalElements ?? 0) > 0,
  };
}

/** True when a plan can be bought: at least one is on sale and this server takes payments. */
export function usePlansOnSale(): boolean {
  const plans = usePlans();
  return plans.data !== undefined && plans.data.provider !== 'NONE' && plans.data.plans.length > 0;
}
