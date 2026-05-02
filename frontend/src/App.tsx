import { lazy, Suspense } from 'react';
import { BrowserRouter, Navigate, Route, Routes, useLocation, useNavigate } from 'react-router-dom';
import Layout from './components/Layout';
import type { UploadKnowledgeBaseResponse } from './api/knowledgebase';
import { ROUTES } from './constants/routes';

const KnowledgeBaseManagePage = lazy(() => import('./pages/KnowledgeBaseManagePage'));
const KnowledgeBaseUploadPage = lazy(() => import('./pages/KnowledgeBaseUploadPage'));
const KnowledgeBaseQueryPage = lazy(() => import('./pages/KnowledgeBaseQueryPage'));

const Loading = () => (
  <div className="flex items-center justify-center min-h-[50vh]">
    <div className="w-10 h-10 border-3 border-slate-200 border-t-primary-500 rounded-full animate-spin" />
  </div>
);

function KnowledgeBaseManagePageWrapper() {
  const navigate = useNavigate();

  return (
    <KnowledgeBaseManagePage
      onUpload={() => navigate(ROUTES.knowledgebaseUpload)}
      onChat={() => navigate(ROUTES.knowledgebaseChat)}
    />
  );
}

function KnowledgeBaseQueryPageWrapper() {
  const navigate = useNavigate();
  const location = useLocation();

  return (
    <KnowledgeBaseQueryPage
      onBack={() => navigate(ROUTES.knowledgebase)}
      onUpload={() => {
        navigate(ROUTES.knowledgebaseUpload, {
          state: { from: location.pathname },
        });
      }}
    />
  );
}

function KnowledgeBaseUploadPageWrapper() {
  const navigate = useNavigate();
  const location = useLocation();
  const state = location.state as { from?: string } | null;

  const handleUploadComplete = (_result: UploadKnowledgeBaseResponse) => {
    navigate(state?.from === ROUTES.knowledgebaseChat ? ROUTES.knowledgebaseChat : ROUTES.knowledgebase);
  };

  return (
    <KnowledgeBaseUploadPage
      onUploadComplete={handleUploadComplete}
      onBack={() => navigate(state?.from || ROUTES.knowledgebase)}
    />
  );
}

function App() {
  return (
    <BrowserRouter>
      <Suspense fallback={<Loading />}>
        <Routes>
          <Route path="/" element={<Layout />}>
            <Route index element={<Navigate to={ROUTES.knowledgebase} replace />} />
            <Route path="knowledgebase" element={<KnowledgeBaseManagePageWrapper />} />
            <Route path="knowledgebase/upload" element={<KnowledgeBaseUploadPageWrapper />} />
            <Route path="knowledgebase/chat" element={<KnowledgeBaseQueryPageWrapper />} />
            <Route path="*" element={<Navigate to={ROUTES.knowledgebase} replace />} />
          </Route>
        </Routes>
      </Suspense>
    </BrowserRouter>
  );
}

export default App;
