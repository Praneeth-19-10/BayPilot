import React, { useEffect, useState } from 'react';
import { useNavigate, useLocation } from 'react-router-dom';
import { useAuth } from '../../context/AuthContext';
import { ShieldAlert, ArrowLeft } from 'lucide-react';

interface AdminProtectedRouteProps {
  children: React.ReactNode;
}

export const AdminProtectedRoute: React.FC<AdminProtectedRouteProps> = ({ children }) => {
  const { user, isLoading } = useAuth();
  const navigate = useNavigate();
  const location = useLocation();
  const [showDeniedBanner, setShowDeniedBanner] = useState<boolean>(false);

  useEffect(() => {
    if (!isLoading) {
      if (!user || user.role !== 'admin') {
        setShowDeniedBanner(true);
        const timer = setTimeout(() => {
          navigate('/', { replace: true, state: { accessDenied: true, attemptedPath: location.pathname + location.search } });
        }, 1800);
        return () => clearTimeout(timer);
      }
    }
  }, [user, isLoading, navigate, location.pathname, location.search]);

  if (isLoading) {
    return (
      <div className="max-w-md mx-auto my-24 p-8 text-center text-[#94A3B8]">
        <div className="w-8 h-8 border-2 border-[#14B8A6] border-t-transparent rounded-full animate-spin mx-auto mb-3" />
        <p className="text-xs font-semibold">Verifying administrative security credentials...</p>
      </div>
    );
  }

  if (!user || user.role !== 'admin') {
    return (
      <div className="max-w-md mx-auto my-20 p-8 bg-red-950/60 border border-red-500/40 rounded-3xl text-center shadow-2xl animate-fade-in text-white">
        <div className="w-14 h-14 bg-red-900/40 border border-red-500/50 rounded-2xl flex items-center justify-center mx-auto mb-4 text-red-400">
          <ShieldAlert className="w-8 h-8" />
        </div>
        <h3 className="text-xl font-bold text-white">403 — Access Denied</h3>
        <p className="text-xs text-red-200/90 mt-2 leading-relaxed">
          The <span className="font-mono font-bold text-red-300">{location.pathname}{location.search}</span> route is restricted strictly to authenticated administrators. Customers are not permitted in the Command Center.
        </p>
        <div className="mt-4 text-[11px] text-[#94A3B8]">
          Redirecting to customer home in a moment...
        </div>
        <button
          onClick={() => navigate('/', { replace: true })}
          className="mt-6 py-2 px-4 rounded-xl bg-[#182232] border border-[#1F2937] hover:bg-[#1F2937] text-xs font-bold text-white inline-flex items-center gap-2 transition-colors"
        >
          <ArrowLeft className="w-3.5 h-3.5" />
          <span>Return to Customer Home</span>
        </button>
      </div>
    );
  }

  return <>{children}</>;
};
