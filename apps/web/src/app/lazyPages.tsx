import { lazy } from 'react';

// Signed-in areas load on demand, so first-time visitors download less.
export const AccountPage = lazy(() => import('@/features/account/AccountPage').then((m) => ({ default: m.AccountPage })));
export const AdminLayout = lazy(() => import('@/components/layout/AdminLayout').then((m) => ({ default: m.AdminLayout })));
export const LibraryPage = lazy(() => import('@/features/admin/library/LibraryPage').then((m) => ({ default: m.LibraryPage })));
export const MaterialPage = lazy(() =>
  import('@/features/admin/library/MaterialPage').then((m) => ({ default: m.MaterialPage })),
);
export const AiSettingsPage = lazy(() =>
  import('@/features/admin/ai/AiSettingsPage').then((m) => ({ default: m.AiSettingsPage })),
);
export const PapersPage = lazy(() => import('@/features/admin/papers/PapersPage').then((m) => ({ default: m.PapersPage })));
export const PaperPage = lazy(() => import('@/features/admin/papers/PaperPage').then((m) => ({ default: m.PaperPage })));
export const AiOverviewPage = lazy(() =>
  import('@/features/admin/overview/AiOverviewPage').then((m) => ({ default: m.AiOverviewPage })),
);
export const AutopilotRunPage = lazy(() =>
  import('@/features/admin/autopilot/AutopilotRunPage').then((m) => ({ default: m.AutopilotRunPage })),
);
export const LabelEditorPage = lazy(() =>
  import('@/features/admin/images/LabelEditorPage').then((m) => ({ default: m.LabelEditorPage })),
);
export const TopicNeedsPage = lazy(() =>
  import('@/features/admin/needs/TopicNeedsPage').then((m) => ({ default: m.TopicNeedsPage })),
);
export const WritingPage = lazy(() => import('@/features/admin/writing/WritingPage').then((m) => ({ default: m.WritingPage })));
export const WritingRequestPage = lazy(() =>
  import('@/features/admin/writing/WritingRequestPage').then((m) => ({ default: m.WritingRequestPage })),
);
export const KnowledgeMapPage = lazy(() =>
  import('@/features/admin/ai/KnowledgeMapPage').then((m) => ({ default: m.KnowledgeMapPage })),
);
export const MaterialSearchPage = lazy(() => import('@/features/admin/ai/SearchPage').then((m) => ({ default: m.SearchPage })));
export const LearnPage = lazy(() => import('@/features/learning/LearnPages').then((m) => ({ default: m.LearnPage })));
export const LearnCategoryPage = lazy(() =>
  import('@/features/learning/LearnPages').then((m) => ({ default: m.LearnCategoryPage })),
);
export const LearnChapterPage = lazy(() =>
  import('@/features/learning/LearnPages').then((m) => ({ default: m.LearnChapterPage })),
);
export const LearningListPage = lazy(() =>
  import('@/features/admin/learning/LearningAdminPages').then((m) => ({ default: m.LearningListPage })),
);
export const LearningCategoryPage = lazy(() =>
  import('@/features/admin/learning/LearningAdminPages').then((m) => ({ default: m.LearningCategoryPage })),
);
export const AppearancePage = lazy(() => import('@/features/admin/appearance/AppearancePage').then((m) => ({ default: m.AppearancePage })));
export const KeysPage = lazy(() => import('@/features/admin/keys/KeysPage').then((m) => ({ default: m.KeysPage })));
export const ReviewsPage = lazy(() => import('@/features/admin/reviews/ReviewsPage').then((m) => ({ default: m.ReviewsPage })));
export const UsersPage = lazy(() => import('@/features/admin/users/UsersPage').then((m) => ({ default: m.UsersPage })));
export const AdminExamsPage = lazy(() => import('@/features/admin/catalog/ExamsPage').then((m) => ({ default: m.ExamsPage })));
export const NewExamPage = lazy(() => import('@/features/admin/setup/ExamSetupPage').then((m) => ({ default: m.NewExamPage })));
export const ExamSetupIndex = lazy(() =>
  import('@/features/admin/setup/ExamSetupPage').then((m) => ({ default: m.ExamSetupIndex })),
);
export const ExamSetupPage = lazy(() =>
  import('@/features/admin/setup/ExamSetupPage').then((m) => ({ default: m.ExamSetupPage })),
);
export const AccessPage = lazy(() => import('@/features/admin/access/AccessPage').then((m) => ({ default: m.AccessPage })));
export const CategoryWorkspacePage = lazy(() =>
  import('@/features/admin/categories/CategoryWorkspacePage').then((m) => ({ default: m.CategoryWorkspacePage })),
);
export const ReviewQueuePage = lazy(() =>
  import('@/features/review/ReviewQueuePage').then((m) => ({ default: m.ReviewQueuePage })),
);
export const LessonReviewQueuePage = lazy(() =>
  import('@/features/review/lessons/LessonReviewQueuePage').then((m) => ({ default: m.LessonReviewQueuePage })),
);
export const LessonReviewPage = lazy(() =>
  import('@/features/review/lessons/LessonReviewPage').then((m) => ({ default: m.LessonReviewPage })),
);
export const ReviewQuestionPage = lazy(() =>
  import('@/features/review/ReviewQuestionPage').then((m) => ({ default: m.ReviewQuestionPage })),
);
export const CategoriesPage = lazy(() =>
  import('@/features/admin/catalog/CategoriesPage').then((m) => ({ default: m.CategoriesPage })),
);
export const ContentLibraryPage = lazy(() =>
  import('@/features/admin/catalog/ContentLibraryPage').then((m) => ({ default: m.ContentLibraryPage })),
);
export const QuestionsPage = lazy(() =>
  import('@/features/admin/questions/QuestionsPage').then((m) => ({ default: m.QuestionsPage })),
);
export const QuestionEditorPage = lazy(() =>
  import('@/features/admin/questions/QuestionEditorPage').then((m) => ({ default: m.QuestionEditorPage })),
);
export const QuestionImportPage = lazy(() =>
  import('@/features/admin/questions/ImportPage').then((m) => ({ default: m.ImportPage })),
);
export const StartPage = lazy(() => import('@/features/attempts/StartPage').then((m) => ({ default: m.StartPage })));
export const AttemptPage = lazy(() => import('@/features/attempts/AttemptPage').then((m) => ({ default: m.AttemptPage })));
export const ProgressPage = lazy(() => import('@/features/progress/ProgressPage').then((m) => ({ default: m.ProgressPage })));
export const PlansPaymentsPage = lazy(() =>
  import('@/features/admin/billing/PlansPaymentsPage').then((m) => ({ default: m.PlansPaymentsPage })),
);
export const FinancePage = lazy(() => import('@/features/admin/finance/FinancePage').then((m) => ({ default: m.FinancePage })));
export const PaymentsPage = lazy(() =>
  import('@/features/admin/finance/PaymentsPage').then((m) => ({ default: m.PaymentsPage })),
);
export const PaymentHistoryPage = lazy(() =>
  import('@/features/account/PaymentHistoryPage').then((m) => ({ default: m.PaymentHistoryPage })),
);
export const ReceiptPage = lazy(() => import('@/features/account/ReceiptPage').then((m) => ({ default: m.ReceiptPage })));
export const PromotionsPage = lazy(() =>
  import('@/features/admin/billing/PromotionsPage').then((m) => ({ default: m.PromotionsPage })),
);
export const CheckoutPage = lazy(() => import('@/features/billing/CheckoutPage').then((m) => ({ default: m.CheckoutPage })));
export const TestPaymentPage = lazy(() =>
  import('@/features/billing/TestPaymentPage').then((m) => ({ default: m.TestPaymentPage })),
);
export const CheckoutReturnPage = lazy(() =>
  import('@/features/billing/CheckoutResultPage').then((m) => ({ default: m.CheckoutReturnPage })),
);
export const CheckoutCancelPage = lazy(() =>
  import('@/features/billing/CheckoutResultPage').then((m) => ({ default: m.CheckoutCancelPage })),
);
export const DashboardPage = lazy(() => import('@/features/dashboard/DashboardPage').then((m) => ({ default: m.DashboardPage })));
export const LearningTopicsPage = lazy(() =>
  import('@/features/admin/learning/TopicsPage').then((m) => ({ default: m.TopicsPage })),
);
export const LearnSavedPage = lazy(() => import('@/features/learning/LearnPages').then((m) => ({ default: m.LearnSavedPage })));
export const LearnSubtopicPage = lazy(() =>
  import('@/features/learning/LearnPages').then((m) => ({ default: m.LearnSubtopicPage })),
);
export const LearningDisplayPage = lazy(() =>
  import('@/features/admin/learning/DisplayPage').then((m) => ({ default: m.DisplayPage })),
);
export const LearningPreviewPage = lazy(() =>
  import('@/features/admin/learning/PreviewPage').then((m) => ({ default: m.PreviewPage })),
);
export const LearningPromptsPage = lazy(() =>
  import('@/features/admin/learning/PromptsPage').then((m) => ({ default: m.PromptsPage })),
);
export const LearningPromptPage = lazy(() =>
  import('@/features/admin/learning/PromptPage').then((m) => ({ default: m.PromptPage })),
);
export const ContentStudioPage = lazy(() =>
  import('@/features/admin/learning/studio/ContentStudioPage').then((m) => ({ default: m.ContentStudioPage })),
);
export const LessonMediaPage = lazy(() =>
  import('@/features/admin/learning/studio/MediaLibraryPage').then((m) => ({ default: m.MediaLibraryPage })),
);
