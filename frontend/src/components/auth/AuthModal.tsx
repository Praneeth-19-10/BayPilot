import React, { useState } from 'react';
import { useAuth } from '../../context/AuthContext';
import { X, Lock, Mail, User as UserIcon, Phone, ShieldCheck, Sparkles } from 'lucide-react';

interface AuthModalProps {
  isOpen: boolean;
  onClose: () => void;
}

export const AuthModal: React.FC<AuthModalProps> = ({ isOpen, onClose }) => {
  const { login, register, loginAsDemoCustomer, loginAsDemoCustomer2, loginAsDemoAdmin } = useAuth();
  const [isRegister, setIsRegister] = useState<boolean>(false);
  const [email, setEmail] = useState<string>('');
  const [password, setPassword] = useState<string>('');
  const [fullName, setFullName] = useState<string>('');
  const [phone, setPhone] = useState<string>('');
  const [error, setError] = useState<string | null>(null);
  const [isLoading, setIsLoading] = useState<boolean>(false);

  if (!isOpen) return null;

  const handleSubmit = async (e: React.FormEvent) => {
    e.preventDefault();
    setError(null);
    setIsLoading(true);

    try {
      if (isRegister) {
        await register({ email, password, full_name: fullName, phone });
      } else {
        await login(email, password);
      }
      onClose();
    } catch (err: any) {
      setError(err.message || 'Authentication failed. Please check credentials.');
    } finally {
      setIsLoading(false);
    }
  };

  const handleQuickCustomer = async () => {
    setIsLoading(true);
    try {
      await loginAsDemoCustomer();
      onClose();
    } catch (e: any) {
      setError(e.message);
    } finally {
      setIsLoading(false);
    }
  };

  const handleQuickCustomer2 = async () => {
    setIsLoading(true);
    try {
      await loginAsDemoCustomer2();
      onClose();
    } catch (e: any) {
      setError(e.message);
    } finally {
      setIsLoading(false);
    }
  };

  const handleQuickAdmin = async () => {
    setIsLoading(true);
    try {
      await loginAsDemoAdmin();
      onClose();
    } catch (e: any) {
      setError(e.message);
    } finally {
      setIsLoading(false);
    }
  };

  return (
    <div className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-black/70 backdrop-blur-md animate-fade-in text-white">
      <div className="relative w-full max-w-md bg-[#131A26] rounded-3xl border border-[#1F2937] shadow-2xl overflow-hidden">
        {/* Header */}
        <div className="px-6 py-5 bg-[#182232] border-b border-[#1F2937] flex items-center justify-between">
          <div>
            <h3 className="text-xl font-bold text-white">
              {isRegister ? 'Create ParkSmart Account' : 'Welcome to ParkSmart'}
            </h3>
            <p className="text-xs text-[#94A3B8] mt-0.5">
              {isRegister ? 'Register for seamless digital parking access' : 'Sign in to access your digital fastpasses'}
            </p>
          </div>
          <button onClick={onClose} className="p-2 rounded-full hover:bg-[#1F2937] text-[#94A3B8] hover:text-white transition-colors">
            <X className="w-5 h-5" />
          </button>
        </div>

        {/* Demo Fast-fill Buttons */}
        <div className="p-6 pb-0">
          <div className="p-3 bg-[#0F766E]/20 rounded-2xl border border-[#14B8A6]/30 mb-4">
            <div className="text-[11px] font-bold text-[#2DD4BF] flex items-center gap-1.5 mb-2">
              <Sparkles className="w-3.5 h-3.5" />
              <span>Multi-User Evaluation — 1-Click Demo Profiles</span>
            </div>
            <div className="grid grid-cols-3 gap-1.5">
              <button
                type="button"
                onClick={handleQuickCustomer}
                title="demo@parksmart.com"
                className="py-2 px-2 rounded-xl bg-[#14B8A6] text-white text-[11px] font-bold hover:bg-[#0D9488] shadow-sm transition-colors text-center"
              >
                Customer 1 (Rahul)
              </button>
              <button
                type="button"
                onClick={handleQuickCustomer2}
                title="customer2@parksmart.com"
                className="py-2 px-2 rounded-xl bg-[#0F766E] text-white text-[11px] font-bold hover:bg-[#115E59] shadow-sm transition-colors text-center"
              >
                Customer 2 (Priya)
              </button>
              <button
                type="button"
                onClick={handleQuickAdmin}
                title="admin@parksmart.com"
                className="py-2 px-2 rounded-xl bg-[#1F2937] border border-slate-700 text-white text-[11px] font-bold hover:bg-[#334155] transition-colors text-center"
              >
                Admin (Manager)
              </button>
            </div>
          </div>
        </div>

        {/* Form */}
        <form onSubmit={handleSubmit} className="p-6 pt-2 space-y-4">
          {error && (
            <div className="p-3 bg-red-950/60 text-red-300 text-xs rounded-xl border border-red-500/40">
              {error}
            </div>
          )}

          {isRegister && (
            <>
              <div>
                <label className="block text-xs font-bold text-[#94A3B8] uppercase tracking-wider mb-1">
                  Full Name
                </label>
                <div className="relative">
                  <UserIcon className="w-4 h-4 absolute left-3.5 top-3.5 text-[#94A3B8]" />
                  <input
                    type="text"
                    required
                    value={fullName}
                    onChange={(e) => setFullName(e.target.value)}
                    placeholder="Rahul Sharma"
                    className="w-full pl-10 pr-4 py-2.5 rounded-xl border border-[#1F2937] bg-[#182232] text-sm text-white placeholder-[#64748B] focus:outline-none focus:ring-2 focus:ring-[#14B8A6]"
                  />
                </div>
              </div>

              <div>
                <label className="block text-xs font-bold text-[#94A3B8] uppercase tracking-wider mb-1">
                  Phone Number
                </label>
                <div className="relative">
                  <Phone className="w-4 h-4 absolute left-3.5 top-3.5 text-[#94A3B8]" />
                  <input
                    type="tel"
                    value={phone}
                    onChange={(e) => setPhone(e.target.value)}
                    placeholder="+91 98765 43210"
                    className="w-full pl-10 pr-4 py-2.5 rounded-xl border border-[#1F2937] bg-[#182232] text-sm text-white placeholder-[#64748B] focus:outline-none focus:ring-2 focus:ring-[#14B8A6]"
                  />
                </div>
              </div>
            </>
          )}

          <div>
            <label className="block text-xs font-bold text-[#94A3B8] uppercase tracking-wider mb-1">
              Email Address
            </label>
            <div className="relative">
              <Mail className="w-4 h-4 absolute left-3.5 top-3.5 text-[#94A3B8]" />
              <input
                type="email"
                required
                value={email}
                onChange={(e) => setEmail(e.target.value)}
                placeholder="name@domain.com"
                className="w-full pl-10 pr-4 py-2.5 rounded-xl border border-[#1F2937] bg-[#182232] text-sm text-white placeholder-[#64748B] focus:outline-none focus:ring-2 focus:ring-[#14B8A6]"
              />
            </div>
          </div>

          <div>
            <label className="block text-xs font-bold text-[#94A3B8] uppercase tracking-wider mb-1">
              Password
            </label>
            <div className="relative">
              <Lock className="w-4 h-4 absolute left-3.5 top-3.5 text-[#94A3B8]" />
              <input
                type="password"
                required
                value={password}
                onChange={(e) => setPassword(e.target.value)}
                placeholder="••••••••"
                className="w-full pl-10 pr-4 py-2.5 rounded-xl border border-[#1F2937] bg-[#182232] text-sm text-white placeholder-[#64748B] focus:outline-none focus:ring-2 focus:ring-[#14B8A6]"
              />
            </div>
          </div>

          <button
            type="submit"
            disabled={isLoading}
            className="w-full py-3 rounded-xl bg-gradient-to-r from-[#0F766E] to-[#14B8A6] hover:from-[#115E59] hover:to-[#0D9488] text-white font-bold text-sm shadow-md transition-all flex items-center justify-center gap-2 mt-4"
          >
            <ShieldCheck className="w-4 h-4" />
            <span>{isLoading ? 'Authenticating...' : isRegister ? 'Create Account' : 'Sign In'}</span>
          </button>

          <div className="text-center text-xs text-[#94A3B8] pt-2">
            {isRegister ? (
              <span>
                Already have an account?{' '}
                <button
                  type="button"
                  onClick={() => setIsRegister(false)}
                  className="font-bold text-[#14B8A6] hover:underline"
                >
                  Sign In
                </button>
              </span>
            ) : (
              <span>
                New to ParkSmart?{' '}
                <button
                  type="button"
                  onClick={() => setIsRegister(true)}
                  className="font-bold text-[#14B8A6] hover:underline"
                >
                  Register here
                </button>
              </span>
            )}
          </div>
        </form>
      </div>
    </div>
  );
};
