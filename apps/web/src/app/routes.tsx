import { Navigate, type RouteObject } from 'react-router';
import { PageError } from '@/components/layout/PageError';
import { PublicLayout } from '@/components/layout/PublicLayout';
import {
  AiSettingsPage,
  AppearancePage,
  KeysPage,
  ReviewsPage,
  LearnCategoryPage,
  LearnChapterPage,
  LearnPage,
  LearningCategoryPage,
  LearningTopicsPage,
  LearningDisplayPage,
  LearningPreviewPage,
  LearningPromptsPage,
  LearningPromptPage,
  ContentStudioPage,
  LessonMediaPage,
  LearnSubtopicPage,
  LearnSavedPage,
  LearningListPage,
  AccessPage,
  AccountPage,
  AdminExamsPage,
  AdminLayout,
  AttemptPage,
  CategoriesPage,
  ReviewQueuePage,
  ReviewQuestionPage,
  LessonReviewQueuePage,
  LessonReviewPage,
  CategoryWorkspacePage,
  CheckoutCancelPage,
  CheckoutPage,
  CheckoutReturnPage,
  ContentLibraryPage,
  DashboardPage,
  ExamSetupIndex,
  ExamSetupPage,
  NewExamPage,
  PlansPaymentsPage,
  PromotionsPage,
  FinancePage,
  LibraryPage,
  MaterialPage,
  KnowledgeMapPage,
  PaperPage,
  PapersPage,
  AiOverviewPage,
  LabelEditorPage,
  AutopilotRunPage,
  TopicNeedsPage,
  WritingPage,
  WritingRequestPage,
  MaterialSearchPage,
  PaymentsPage,
  PaymentHistoryPage,
  ReceiptPage,
  ProgressPage,
  QuestionEditorPage,
  QuestionImportPage,
  QuestionsPage,
  StartPage,
  TestPaymentPage,
  UsersPage,
} from './lazyPages';
import { ForgotPasswordPage } from '@/features/auth/ForgotPasswordPage';
import { RegisterPage } from '@/features/auth/RegisterPage';
import { SetPasswordPage } from '@/features/auth/SetPasswordPage';
import { SignInPage } from '@/features/auth/SignInPage';
import { CataloguePage } from '@/features/exams/CataloguePage';
import { ExamPage } from '@/features/exams/ExamPage';
import { HomePage } from '@/features/home/HomePage';
import { PlansPage } from '@/features/billing/PlansPage';
import { NotFoundPage } from '@/features/NotFoundPage';
import { RequireAuth, RequireRole } from '@/lib/auth/guards';
import { GuestArea } from '@/features/guest/GuestArea';

/** A page that breaks or can't be downloaded says so inside the site's frame, so the menu still works. */
const insideFrame = (pages: RouteObject[]): RouteObject[] => pages.map((page) => ({ errorElement: <PageError />, ...page }));

/**
 * Route table. Exams use one dynamic route; there is never a page per exam.
 * Guards only shape the experience; the API enforces sign-in and roles on every request.
 */
export const routes: RouteObject[] = [
  {
    element: <PublicLayout />,
    errorElement: <PageError />,
    children: insideFrame([
      { index: true, element: <HomePage /> },
      { path: 'exams', element: <CataloguePage /> },
      { path: 'learn', element: <LearnPage /> },
      { path: 'learn/saved', element: <LearnSavedPage /> },
      { path: 'learn/:categorySlug', element: <LearnCategoryPage /> },
      { path: 'learn/:categorySlug/sections/:sectionKey', element: <LearnCategoryPage /> },
      { path: 'learn/:categorySlug/chapters/:chapterId', element: <LearnChapterPage /> },
      { path: 'learn/:categorySlug/chapters/:chapterId/subtopics/:subtopicId', element: <LearnSubtopicPage /> },
      { path: 'exams/:slug', element: <ExamPage /> },
      {
        path: 'exams/:slug/start/:mode',
        element: (
          <RequireAuth>
            <StartPage />
          </RequireAuth>
        ),
      },
      // Guest exams (Phase 10): no sign-in, exams opened to guests only.
      {
        path: 'try/:slug/:mode',
        element: (
          <GuestArea start>
            <StartPage />
          </GuestArea>
        ),
      },
      {
        path: 'try/attempts/:attemptId',
        element: (
          <GuestArea>
            <AttemptPage />
          </GuestArea>
        ),
      },
      {
        path: 'dashboard',
        element: (
          <RequireAuth>
            <DashboardPage />
          </RequireAuth>
        ),
      },
      {
        path: 'progress',
        element: (
          <RequireAuth>
            <ProgressPage />
          </RequireAuth>
        ),
      },
      {
        path: 'attempts/:attemptId',
        element: (
          <RequireAuth>
            <AttemptPage />
          </RequireAuth>
        ),
      },
      { path: 'plans', element: <PlansPage /> },
      {
        path: 'checkout/:planId',
        element: (
          <RequireAuth>
            <CheckoutPage />
          </RequireAuth>
        ),
      },
      {
        path: 'checkout/test/:transactionId',
        element: (
          <RequireAuth>
            <TestPaymentPage />
          </RequireAuth>
        ),
      },
      {
        // PayHere sends the student back to these two; "return" doesn't mean the payment worked.
        path: 'checkout/return',
        element: (
          <RequireAuth>
            <CheckoutReturnPage />
          </RequireAuth>
        ),
      },
      { path: 'checkout/cancel', element: <CheckoutCancelPage /> },
      { path: 'signin', element: <SignInPage /> },
      { path: 'register', element: <RegisterPage /> },
      { path: 'forgot-password', element: <ForgotPasswordPage /> },
      // links in emails; the code is after "#", so it never reaches a server log
      { path: 'set-password', element: <SetPasswordPage /> },
      {
        path: 'account',
        element: (
          <RequireAuth>
            <AccountPage />
          </RequireAuth>
        ),
      },
      {
        path: 'account/payments',
        element: (
          <RequireAuth>
            <PaymentHistoryPage />
          </RequireAuth>
        ),
      },
      {
        path: 'account/payments/:transactionId/receipt',
        element: (
          <RequireAuth>
            <ReceiptPage />
          </RequireAuth>
        ),
      },
      {
        path: 'review',
        element: (
          <RequireRole role={['ADMIN', 'REVIEWER']}>
            <ReviewQueuePage />
          </RequireRole>
        ),
      },
      {
        path: 'review/lessons',
        element: (
          <RequireRole role={['ADMIN', 'REVIEWER']}>
            <LessonReviewQueuePage />
          </RequireRole>
        ),
      },
      {
        path: 'review/lessons/:documentId/:number',
        element: (
          <RequireRole role={['ADMIN', 'REVIEWER']}>
            <LessonReviewPage />
          </RequireRole>
        ),
      },
      {
        path: 'review/:questionId',
        element: (
          <RequireRole role={['ADMIN', 'REVIEWER']}>
            <ReviewQuestionPage />
          </RequireRole>
        ),
      },
      {
        path: 'admin',
        element: (
          <RequireRole role="ADMIN">
            <AdminLayout />
          </RequireRole>
        ),
        children: [
          { index: true, element: <Navigate to="exams" replace /> },
          { path: 'exams', element: <AdminExamsPage /> },
          { path: 'exams/new', element: <NewExamPage /> },
          { path: 'exams/:examId', element: <ExamSetupIndex /> },
          { path: 'exams/:examId/:step', element: <ExamSetupPage /> },
          { path: 'categories', element: <CategoriesPage /> },
          { path: 'learning', element: <LearningListPage /> },
          { path: 'learning/:categoryId', element: <LearningCategoryPage /> },
          { path: 'learning/:categoryId/items/:nodeId', element: <LearningTopicsPage /> },
          { path: 'learning/:categoryId/chapters/:nodeId/display', element: <LearningDisplayPage /> },
          { path: 'learning/:categoryId/items/:nodeId/preview', element: <LearningPreviewPage /> },
          { path: 'learning/:categoryId/prompts', element: <LearningPromptsPage /> },
          { path: 'learning/:categoryId/prompts/:promptId', element: <LearningPromptPage /> },
          { path: 'learning/:categoryId/studio', element: <ContentStudioPage /> },
          { path: 'learning/:categoryId/media', element: <LessonMediaPage /> },
          { path: 'categories/:categoryId', element: <CategoryWorkspacePage /> },
          { path: 'access', element: <AccessPage /> },
          { path: 'plans', element: <PlansPaymentsPage /> },
          { path: 'promotions', element: <PromotionsPage /> },
          { path: 'finance', element: <FinancePage /> },
          { path: 'payments', element: <PaymentsPage /> },
          { path: 'content', element: <ContentLibraryPage /> },
          { path: 'questions', element: <QuestionsPage /> },
          { path: 'questions/new', element: <QuestionEditorPage /> },
          { path: 'questions/import', element: <QuestionImportPage /> },
          { path: 'questions/:questionId', element: <QuestionEditorPage /> },
          { path: 'library', element: <LibraryPage /> },
          { path: 'library/:materialId', element: <MaterialPage /> },
          { path: 'ai', element: <AiSettingsPage /> },
          { path: 'ai/search', element: <MaterialSearchPage /> },
          { path: 'ai/map', element: <KnowledgeMapPage /> },
          { path: 'ai/papers', element: <PapersPage /> },
          { path: 'ai/papers/:extractionId', element: <PaperPage /> },
          { path: 'ai/overview', element: <AiOverviewPage /> },
          { path: 'ai/needs', element: <TopicNeedsPage /> },
          { path: 'ai/images/:materialId', element: <LabelEditorPage /> },
          { path: 'ai/autopilot/:runId', element: <AutopilotRunPage /> },
          { path: 'ai/writing', element: <WritingPage /> },
          { path: 'ai/writing/:requestId', element: <WritingRequestPage /> },
          { path: 'appearance', element: <AppearancePage /> },
          { path: 'keys', element: <KeysPage /> },
          { path: 'reviews', element: <ReviewsPage /> },
          { path: 'users', element: <UsersPage /> },
        ],
      },
      { path: '*', element: <NotFoundPage /> },
    ]),
  },
];
