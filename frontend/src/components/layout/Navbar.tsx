import React, { useState } from 'react';
import { useAuth } from '../../context/AuthContext';
import { LogOut, Car, Building2, LayoutDashboard, User as UserIcon, Shield, X } from 'lucide-react';

interface NavbarProps {
  currentTab: 'home' | 'malls' | 'reservations' | 'admin';
  onChangeTab: (tab: 'home' | 'malls' | 'reservations' | 'admin') => void;
  onOpenAuth: () => void;
}

export const Navbar: React.FC<NavbarProps> = ({ currentTab, onChangeTab, onOpenAuth }) => {
  const { user, logout, loginAsDemoCustomer, loginAsDemoAdmin } = useAuth();
  const [showProfileModal, setShowProfileModal] = useState<boolean>(false);

  const isAdmin = user?.role === 'admin';
  const isCustomer = user?.role === 'customer';

  return (
    <header className="sticky top-0 z-40 w-full bg-[#111827]/90 backdrop-blur-md border-b border-[#1F2937] shadow-soft-sm">
      <div className="max-w-7xl mx-auto px-4 sm:px-6 lg:px-8 h-20 flex items-center justify-between">
        {/* Brand Logo */}
        <div
          onClick={() => onChangeTab('home')}
          className="flex items-center gap-3 cursor-pointer group"
        >
          <div className="w-11 h-11 rounded-2xl bg-[#0F766E] flex items-center justify-center text-white shadow-soft-md group-hover:scale-105 transition-transform border border-[#14B8A6]/40">
            <span className="font-extrabold text-xl tracking-tighter">P</span>
          </div>
          <div>
            <div className="flex items-center gap-1.5">
              <span className="font-extrabold text-xl text-[#F8FAFC] tracking-tight">ParkSmart</span>
              <span className="text-[10px] font-bold text-[#2DD4BF] bg-[#134E4A] px-2 py-0.5 rounded-full uppercase border border-[#14B8A6]/30">
                AI Vision
              </span>
            </div>
            <p className="text-[11px] text-[#94A3B8] hidden sm:block">
              Smart Parking & Commercial Facility Management
            </p>
          </div>
        </div>

        {/* Navigation Tabs - Strict Role-Based Display */}
        <nav className="flex items-center gap-1 sm:gap-2">
          {/* Home: Visible to all */}
          <button
            onClick={() => onChangeTab('home')}
            className={`px-3.5 py-2 rounded-xl text-xs sm:text-sm font-semibold transition-all ${
              currentTab === 'home'
                ? 'bg-[#0F766E] text-white shadow-soft-sm border border-[#14B8A6]/40'
                : 'text-[#94A3B8] hover:bg-[#1F2937] hover:text-[#F8FAFC]'
            }`}
          >
            Home
          </button>

          {/* Malls & Parking: Visible to all */}
          <button
            onClick={() => onChangeTab('malls')}
            className={`px-3.5 py-2 rounded-xl text-xs sm:text-sm font-semibold transition-all flex items-center gap-1.5 ${
              currentTab === 'malls'
                ? 'bg-[#0F766E] text-white shadow-soft-sm border border-[#14B8A6]/40'
                : 'text-[#94A3B8] hover:bg-[#1F2937] hover:text-[#F8FAFC]'
            }`}
          >
            <Building2 className="w-4 h-4" />
            <span>Malls & Parking</span>
          </button>

          {/* My FastPass: ONLY visible to Customers (or unauthenticated before sign in) */}
          {(!user || isCustomer) && (
            <button
              onClick={() => {
                if (!user) onOpenAuth();
                else onChangeTab('reservations');
              }}
              className={`px-3.5 py-2 rounded-xl text-xs sm:text-sm font-semibold transition-all flex items-center gap-1.5 ${
                currentTab === 'reservations'
                  ? 'bg-[#0F766E] text-white shadow-soft-sm border border-[#14B8A6]/40'
                  : 'text-[#94A3B8] hover:bg-[#1F2937] hover:text-[#F8FAFC]'
              }`}
            >
              <Car className="w-4 h-4" />
              <span>My FastPass</span>
            </button>
          )}

          {/* Admin Center: ONLY visible to authenticated ADMIN users */}
          {isAdmin && (
            <button
              onClick={() => onChangeTab('admin')}
              className={`px-3.5 py-2 rounded-xl text-xs sm:text-sm font-semibold transition-all flex items-center gap-1.5 ${
                currentTab === 'admin'
                  ? 'bg-[#1E293B] text-white shadow-soft-sm border border-[#38BDF8]/40'
                  : 'text-[#94A3B8] hover:bg-[#1F2937] hover:text-[#F8FAFC]'
              }`}
            >
              <LayoutDashboard className="w-4 h-4 text-[#2DD4BF]" />
              <span>Admin Center</span>
            </button>
          )}
        </nav>

        {/* User Account / Profile / Demo controls */}
        <div className="flex items-center gap-2">
          {user ? (
            <div className="flex items-center gap-2">
              <button
                onClick={() => setShowProfileModal(true)}
                className="flex items-center gap-2 px-3 py-1.5 rounded-xl border border-[#374151] bg-[#1F2937] hover:bg-[#374151] transition-colors text-left"
                title="Click to view Profile Details"
              >
                <div className="w-7 h-7 rounded-lg bg-[#0F766E]/40 border border-[#14B8A6]/40 flex items-center justify-center text-[#2DD4BF]">
                  {isAdmin ? <Shield className="w-3.5 h-3.5" /> : <UserIcon className="w-3.5 h-3.5" />}
                </div>
                <div className="hidden md:flex flex-col text-right">
                  <span className="text-xs font-bold text-[#F8FAFC]">{user.full_name}</span>
                  <span className="text-[10px] text-[#2DD4BF] uppercase font-bold tracking-wider">
                    {isAdmin ? 'Administrator Profile' : 'Customer Profile'}
                  </span>
                </div>
              </button>

              <button
                onClick={() => {
                  logout();
                  onChangeTab('home');
                }}
                title="Sign out"
                className="p-2.5 rounded-xl border border-[#374151] bg-[#1F2937] text-[#94A3B8] hover:text-[#EF4444] hover:bg-[#7F1D1D]/30 transition-colors"
              >
                <LogOut className="w-4 h-4" />
              </button>
            </div>
          ) : (
            <div className="flex items-center gap-2">
              <button
                onClick={onOpenAuth}
                className="px-4 py-2 rounded-xl text-xs font-bold text-[#2DD4BF] bg-[#134E4A] hover:bg-[#0F766E] hover:text-white transition-colors border border-[#14B8A6]/30"
              >
                Sign In
              </button>
              <div className="hidden lg:flex items-center gap-1.5 text-[11px]">
                <button
                  onClick={loginAsDemoCustomer}
                  className="px-2.5 py-1.5 rounded-lg border border-[#374151] bg-[#1F2937] text-[#94A3B8] hover:text-white hover:bg-[#374151] transition-colors"
                >
                  Customer 1
                </button>
                <button
                  onClick={loginAsDemoAdmin}
                  className="px-2.5 py-1.5 rounded-lg border border-[#0F766E] bg-[#0F766E]/30 text-[#2DD4BF] hover:bg-[#0F766E] hover:text-white transition-colors"
                >
                  Admin
                </button>
              </div>
            </div>
          )}
        </div>
      </div>

      {/* User Profile Modal */}
      {showProfileModal && user && (
        <div className="fixed inset-0 z-50 flex items-center justify-center p-4 bg-black/75 backdrop-blur-md animate-fade-in text-white">
          <div className="relative w-full max-w-sm bg-[#131A26] rounded-3xl border border-[#1F2937] shadow-2xl p-6">
            <div className="flex items-center justify-between pb-4 border-b border-[#1F2937]">
              <div className="flex items-center gap-2">
                <div className="w-9 h-9 rounded-xl bg-[#0F766E]/30 border border-[#14B8A6]/40 flex items-center justify-center text-[#2DD4BF]">
                  {isAdmin ? <Shield className="w-5 h-5" /> : <UserIcon className="w-5 h-5" />}
                </div>
                <div>
                  <h3 className="font-bold text-base text-white">
                    {isAdmin ? 'Administrator Profile' : 'Customer Profile'}
                  </h3>
                  <span className="text-[10px] text-[#94A3B8]">Authenticated Session Details</span>
                </div>
              </div>
              <button
                onClick={() => setShowProfileModal(false)}
                className="p-1.5 rounded-full hover:bg-[#1F2937] text-[#94A3B8] hover:text-white"
              >
                <X className="w-5 h-5" />
              </button>
            </div>

            <div className="py-4 space-y-3 text-xs">
              <div className="flex justify-between items-center py-1.5 border-b border-white/5">
                <span className="text-[#94A3B8]">Account ID:</span>
                <span className="font-mono font-bold text-white">USER #{user.id}</span>
              </div>
              <div className="flex justify-between items-center py-1.5 border-b border-white/5">
                <span className="text-[#94A3B8]">Full Name:</span>
                <span className="font-bold text-white">{user.full_name}</span>
              </div>
              <div className="flex justify-between items-center py-1.5 border-b border-white/5">
                <span className="text-[#94A3B8]">Email Address:</span>
                <span className="font-mono text-white">{user.email}</span>
              </div>
              <div className="flex justify-between items-center py-1.5 border-b border-white/5">
                <span className="text-[#94A3B8]">Authorized Role:</span>
                <span
                  className={`px-2 py-0.5 rounded-full text-[10px] font-bold uppercase tracking-wider ${
                    isAdmin
                      ? 'bg-amber-950/60 border border-amber-500/40 text-amber-300'
                      : 'bg-[#0F766E]/40 border border-[#14B8A6]/40 text-[#2DD4BF]'
                  }`}
                >
                  {user.role}
                </span>
              </div>
              {user.phone && (
                <div className="flex justify-between items-center py-1.5 border-b border-white/5">
                  <span className="text-[#94A3B8]">Phone:</span>
                  <span className="text-white">{user.phone}</span>
                </div>
              )}
            </div>

            <div className="pt-2 flex gap-2">
              <button
                onClick={() => {
                  setShowProfileModal(false);
                  logout();
                  onChangeTab('home');
                }}
                className="w-full py-2.5 rounded-xl bg-red-950/40 border border-red-500/30 hover:bg-red-900/50 text-red-300 font-bold text-xs flex items-center justify-center gap-2 transition-colors"
              >
                <LogOut className="w-4 h-4" />
                <span>Log Out of Session</span>
              </button>
            </div>
          </div>
        </div>
      )}
    </header>
  );
};
