import { useState, useEffect } from 'react';
import { BrowserRouter, Routes, Route, Navigate, useNavigate, useLocation } from 'react-router-dom';
import { QueryClient, QueryClientProvider } from '@tanstack/react-query';
import { AuthProvider } from './context/AuthContext';
import { Navbar } from './components/layout/Navbar';
import { AuthModal } from './components/auth/AuthModal';
import { AdminProtectedRoute } from './components/auth/AdminProtectedRoute';
import { HomePage } from './pages/customer/HomePage';
import { MallDiscoveryPage } from './pages/customer/MallDiscoveryPage';
import { ReservationsPage } from './pages/customer/ReservationsPage';
import { AdminDashboardPage } from './pages/admin/AdminDashboardPage';
import { ShieldAlert, X } from 'lucide-react';

const queryClient = new QueryClient({
  defaultOptions: {
    queries: {
      staleTime: 5000,
      refetchOnWindowFocus: false,
      retry: 1,
    },
  },
});

function AppContent() {
  const navigate = useNavigate();
  const location = useLocation();
  const [selectedMallId, setSelectedMallId] = useState<number | null>(null);
  const [isAuthOpen, setIsAuthOpen] = useState<boolean>(false);
  const [accessDeniedToast, setAccessDeniedToast] = useState<string | null>(null);

  // Derive currentTab from path
  const isAdminRoute = location.pathname.startsWith('/admin');
  const currentTab: 'home' | 'malls' | 'reservations' | 'admin' = isAdminRoute
    ? 'admin'
    : location.pathname.startsWith('/malls')
    ? 'malls'
    : location.pathname.startsWith('/reservations') || location.pathname.startsWith('/fastpass')
    ? 'reservations'
    : 'home';

  const handleChangeTab = (tab: 'home' | 'malls' | 'reservations' | 'admin') => {
    if (tab === 'home') navigate('/');
    else if (tab === 'malls') navigate('/malls');
    else if (tab === 'reservations') navigate('/reservations');
    else if (tab === 'admin') navigate('/admin');
  };

  const handleSelectMall = (mallId: number) => {
    setSelectedMallId(mallId);
    navigate('/malls');
  };

  // Check if routed here with access denied flag
  useEffect(() => {
    if (location.state && (location.state as any).accessDenied) {
      setAccessDeniedToast(
        `Access to ${(location.state as any).attemptedPath || 'Admin Center'} was denied: Administrator privileges required.`
      );
      const timer = setTimeout(() => setAccessDeniedToast(null), 5000);
      return () => clearTimeout(timer);
    }
  }, [location.state]);

  return (
    <div className="min-h-screen bg-[#0B0F17] text-[#F8FAFC] flex flex-col font-sans selection:bg-[#14B8A6] selection:text-white">
      {/* Access Denied Notification Banner */}
      {accessDeniedToast && (
        <div className="bg-red-950/90 border-b border-red-500/40 text-red-200 px-4 py-2.5 text-xs font-semibold flex items-center justify-between animate-fade-in sticky top-0 z-50">
          <div className="max-w-7xl mx-auto w-full flex items-center justify-between">
            <div className="flex items-center gap-2">
              <ShieldAlert className="w-4 h-4 text-red-400 flex-shrink-0" />
              <span>{accessDeniedToast}</span>
            </div>
            <button
              onClick={() => setAccessDeniedToast(null)}
              className="p-1 hover:bg-red-900/40 rounded-lg text-red-300"
            >
              <X className="w-4 h-4" />
            </button>
          </div>
        </div>
      )}

      {/* Top Navigation - Only on customer routes, Admin has dedicated Enterprise Global Header */}
      {!isAdminRoute && (
        <Navbar
          currentTab={currentTab}
          onChangeTab={handleChangeTab}
          onOpenAuth={() => setIsAuthOpen(true)}
        />
      )}

      {/* Main Content Router */}
      <main className="flex-1 flex flex-col">
        <Routes>
          {/* Public & Customer Routes */}
          <Route
            path="/"
            element={
              <HomePage
                onSelectMall={handleSelectMall}
                onExploreMalls={() => navigate('/malls')}
              />
            }
          />
          <Route
            path="/malls"
            element={
              <MallDiscoveryPage
                initialMallId={selectedMallId}
                onNavigateHome={() => navigate('/')}
              />
            }
          />
          <Route path="/reservations" element={<ReservationsPage />} />
          <Route path="/fastpass" element={<ReservationsPage />} />

          {/* Protected Administrator Routes with React Router */}
          <Route
            path="/admin"
            element={
              <AdminProtectedRoute>
                <AdminDashboardPage />
              </AdminProtectedRoute>
            }
          />
          <Route
            path="/admin/*"
            element={
              <AdminProtectedRoute>
                <AdminDashboardPage />
              </AdminProtectedRoute>
            }
          />

          {/* Catch-all redirect */}
          <Route path="*" element={<Navigate to="/" replace />} />
        </Routes>
      </main>

      {/* Global Auth Modal */}
      <AuthModal isOpen={isAuthOpen} onClose={() => setIsAuthOpen(false)} />

      {/* Consumer Footer - Only on customer routes */}
      {!isAdminRoute && (
        <footer className="w-full bg-[#111827] border-t border-[#1F2937] py-8 mt-16 text-xs text-[#94A3B8]">
          <div className="max-w-7xl mx-auto px-4 sm:px-6 lg:px-8 flex flex-col md:flex-row items-center justify-between gap-4">
            <div className="flex items-center gap-2">
              <span className="font-extrabold text-[#14B8A6] text-sm">ParkSmart</span>
              <span>•</span>
              <span>AI-Powered Smart Parking & Facility Management</span>
            </div>
            <div className="text-center md:text-right">
              <span className="text-[#E2E8F0] font-medium">Information Science & Engineering Capstone Project</span>
              <div className="text-[11px] text-[#64748B] mt-0.5">
                React • TypeScript • Tailwind CSS • FastAPI • PostgreSQL / SQLite • Ultralytics YOLO • OpenCV
              </div>
            </div>
          </div>
        </footer>
      )}
    </div>
  );
}

export default function App() {
  return (
    <QueryClientProvider client={queryClient}>
      <BrowserRouter>
        <AuthProvider>
          <AppContent />
        </AuthProvider>
      </BrowserRouter>
    </QueryClientProvider>
  );
}
