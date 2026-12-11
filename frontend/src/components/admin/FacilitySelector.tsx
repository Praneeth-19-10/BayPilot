import React, { useState, useRef, useEffect } from 'react';
import { AdminMallSummary } from '../../types';
import { Building2, ChevronDown, Check, Search, Layers, ShieldCheck, AlertCircle } from 'lucide-react';

interface FacilitySelectorProps {
  malls: AdminMallSummary[];
  selectedMallId: number | null;
  onSelectMall: (mallId: number | null) => void;
  isLoading?: boolean;
}

export const FacilitySelector: React.FC<FacilitySelectorProps> = ({
  malls,
  selectedMallId,
  onSelectMall,
  isLoading = false,
}) => {
  const [isOpen, setIsOpen] = useState(false);
  const [searchTerm, setSearchTerm] = useState('');
  const dropdownRef = useRef<HTMLDivElement>(null);

  // Close dropdown on click outside
  useEffect(() => {
    const handleClickOutside = (event: MouseEvent) => {
      if (dropdownRef.current && !dropdownRef.current.contains(event.target as Node)) {
        setIsOpen(false);
      }
    };
    document.addEventListener('mousedown', handleClickOutside);
    return () => document.removeEventListener('mousedown', handleClickOutside);
  }, []);

  // Close dropdown on Escape key
  useEffect(() => {
    const handleKeyDown = (e: KeyboardEvent) => {
      if (e.key === 'Escape') {
        setIsOpen(false);
      }
    };
    window.addEventListener('keydown', handleKeyDown);
    return () => window.removeEventListener('keydown', handleKeyDown);
  }, []);

  const selectedMall = malls.find((m) => m.id === selectedMallId);

  const filteredMalls = malls.filter((m) => {
    const term = searchTerm.toLowerCase();
    return (
      m.name.toLowerCase().includes(term) ||
      m.city.toLowerCase().includes(term) ||
      (m.address && m.address.toLowerCase().includes(term))
    );
  });

  const totalPortfolioCapacity = malls.reduce((acc, m) => acc + (m.total_capacity || 0), 0);
  const totalPortfolioAvailable = malls.reduce((acc, m) => acc + (m.available_count || 0), 0);

  return (
    <div className="relative" ref={dropdownRef}>
      {/* Dropdown Trigger Button */}
      <button
        type="button"
        onClick={() => setIsOpen(!isOpen)}
        aria-expanded={isOpen}
        aria-haspopup="listbox"
        className={`flex items-center gap-2.5 px-3 py-1.5 rounded-xl border text-xs font-bold transition-all text-left ${
          isOpen
            ? 'bg-[#182232] border-[#14B8A6] shadow-lg shadow-teal-500/10'
            : 'bg-[#131A26] border-[#1F2937] hover:border-[#14B8A6]/50'
        }`}
        title="Switch Facility Context or View Aggregate Portfolio"
      >
        <div className="w-6 h-6 rounded-lg bg-[#14B8A6]/20 border border-[#14B8A6]/30 flex items-center justify-center text-[#2DD4BF] shrink-0">
          <Building2 className="w-3.5 h-3.5" />
        </div>

        <div className="flex flex-col">
          <div className="flex items-center gap-1.5">
            <span className="text-white font-extrabold max-w-[200px] truncate">
              {selectedMall ? selectedMall.name : 'All Facilities (Bangalore Portfolio)'}
            </span>
            {selectedMall && (
              <span
                className={`w-2 h-2 rounded-full shrink-0 ${
                  selectedMall.status === 'OPERATIONAL'
                    ? 'bg-emerald-400'
                    : selectedMall.status === 'EMPTY_FACILITY'
                    ? 'bg-blue-400'
                    : 'bg-amber-400'
                }`}
              />
            )}
          </div>

          <div className="text-[10px] text-[#94A3B8] font-mono leading-none mt-0.5">
            {selectedMall ? (
              <span>
                {selectedMall.city} • {selectedMall.total_capacity} Bays ({selectedMall.status})
              </span>
            ) : (
              <span>
                Portfolio Aggregate • {malls.length} Facilities ({totalPortfolioCapacity} Bays)
              </span>
            )}
          </div>
        </div>

        <ChevronDown
          className={`w-3.5 h-3.5 text-[#64748B] transition-transform duration-200 ml-1 shrink-0 ${
            isOpen ? 'rotate-180 text-[#14B8A6]' : ''
          }`}
        />
      </button>

      {/* Dropdown Menu Panel */}
      {isOpen && (
        <div className="absolute left-0 mt-2 w-84 sm:w-96 bg-[#101722] border border-[#1F2937] rounded-2xl shadow-2xl z-50 overflow-hidden animate-fade-in backdrop-blur-xl">
          {/* Header & Search */}
          <div className="p-3 border-b border-[#1F2937] bg-[#131A26]/80">
            <div className="flex items-center justify-between mb-2">
              <span className="text-[11px] font-bold text-[#64748B] uppercase tracking-wider">
                Select Facility Context
              </span>
              <span className="text-[10px] font-mono text-[#14B8A6]">
                {malls.length} Facilities Configured
              </span>
            </div>

            <div className="relative">
              <Search className="w-3.5 h-3.5 text-[#64748B] absolute left-2.5 top-1/2 -translate-y-1/2 pointer-events-none" />
              <input
                type="text"
                value={searchTerm}
                onChange={(e) => setSearchTerm(e.target.value)}
                placeholder="Search by facility name or city..."
                className="w-full bg-[#0B0F17] border border-[#1F2937] rounded-xl pl-8 pr-3 py-1.5 text-xs text-white placeholder-[#64748B] focus:outline-none focus:border-[#14B8A6] font-medium"
                autoFocus
              />
            </div>
          </div>

          <div className="max-h-80 overflow-y-auto divide-y divide-[#1F2937]/50 p-1.5 space-y-1">
            {/* Option 1: All Facilities (Bangalore Portfolio) */}
            <div
              onClick={() => {
                onSelectMall(null);
                setIsOpen(false);
              }}
              className={`p-2.5 rounded-xl cursor-pointer transition-all flex items-center justify-between ${
                selectedMallId === null
                  ? 'bg-[#14B8A6]/20 border border-[#14B8A6]/40 text-white'
                  : 'hover:bg-[#182232] text-[#94A3B8] hover:text-white'
              }`}
            >
              <div className="flex items-center gap-3">
                <div
                  className={`w-8 h-8 rounded-xl flex items-center justify-center shrink-0 ${
                    selectedMallId === null
                      ? 'bg-[#14B8A6] text-white shadow-md shadow-teal-500/30'
                      : 'bg-[#182232] text-[#94A3B8]'
                  }`}
                >
                  <Layers className="w-4 h-4" />
                </div>
                <div>
                  <div className="text-xs font-extrabold text-white flex items-center gap-2">
                    <span>All Facilities (Bangalore Portfolio)</span>
                    <span className="px-1.5 py-0.5 rounded text-[9px] font-mono bg-[#182232] text-[#14B8A6] border border-[#14B8A6]/30">
                      AGGREGATE
                    </span>
                  </div>
                  <div className="text-[10px] text-[#94A3B8] mt-0.5 font-mono">
                    Combined Portfolio Metrics • {totalPortfolioCapacity} Total Bays ({totalPortfolioAvailable} Available)
                  </div>
                </div>
              </div>

              {selectedMallId === null && (
                <div className="w-5 h-5 rounded-full bg-[#14B8A6] flex items-center justify-center text-white shrink-0">
                  <Check className="w-3 h-3 stroke-[3]" />
                </div>
              )}
            </div>

            {/* Individual Facilities Divider Header */}
            <div className="px-2 pt-2 pb-1 text-[10px] font-bold text-[#64748B] uppercase tracking-wider">
              Individual Operating Units
            </div>

            {/* Filtered Mall List */}
            {filteredMalls.map((mall) => {
              const isSelected = selectedMallId === mall.id;
              return (
                <div
                  key={mall.id}
                  onClick={() => {
                    onSelectMall(mall.id);
                    setIsOpen(false);
                  }}
                  className={`p-2.5 rounded-xl cursor-pointer transition-all flex items-center justify-between ${
                    isSelected
                      ? 'bg-[#14B8A6]/20 border border-[#14B8A6]/40 text-white'
                      : 'hover:bg-[#182232] text-[#94A3B8] hover:text-white'
                  }`}
                >
                  <div className="flex items-center gap-3">
                    <div
                      className={`w-8 h-8 rounded-xl flex items-center justify-center shrink-0 ${
                        isSelected
                          ? 'bg-[#14B8A6] text-white shadow-md shadow-teal-500/30'
                          : 'bg-[#182232] text-[#94A3B8]'
                      }`}
                    >
                      <Building2 className="w-4 h-4" />
                    </div>
                    <div>
                      <div className="text-xs font-extrabold text-white flex items-center gap-2">
                        <span>{mall.name}</span>
                        <span
                          className={`px-1.5 py-0.2 rounded text-[9px] font-bold uppercase ${
                            mall.status === 'OPERATIONAL'
                              ? 'bg-emerald-950/80 text-emerald-300 border border-emerald-500/30'
                              : mall.status === 'EMPTY_FACILITY'
                              ? 'bg-blue-950/80 text-blue-300 border border-blue-500/30'
                              : 'bg-amber-950/80 text-amber-300 border border-amber-500/30'
                          }`}
                        >
                          {mall.status}
                        </span>
                      </div>
                      <div className="text-[10px] text-[#94A3B8] mt-0.5">
                        {mall.city} • {mall.total_floors} Floors • {mall.total_capacity} Bays ({mall.available_count} Free)
                      </div>
                    </div>
                  </div>

                  {isSelected && (
                    <div className="w-5 h-5 rounded-full bg-[#14B8A6] flex items-center justify-center text-white shrink-0">
                      <Check className="w-3 h-3 stroke-[3]" />
                    </div>
                  )}
                </div>
              );
            })}

            {filteredMalls.length === 0 && (
              <div className="p-4 text-center text-xs text-[#64748B]">
                No facilities matching "{searchTerm}"
              </div>
            )}
          </div>

          {/* Footer note */}
          <div className="px-3 py-2 bg-[#0B0F17] border-t border-[#1F2937] text-[10px] text-[#64748B] flex items-center justify-between">
            <span>Enterprise Scoping Active</span>
            <span className="font-mono text-emerald-400">Isolated Telemetry</span>
          </div>
        </div>
      )}
    </div>
  );
};
