import React, { useState } from 'react';
import { AdminFinancials } from '../../types';
import {
  DollarSign, ShieldAlert, CheckCircle2, AlertOctagon,
  CreditCard, Search, ArrowDownRight, ShieldCheck, FileText
} from 'lucide-react';

interface Props {
  financials: AdminFinancials | null;
}

export const FinancialAnalyticsView: React.FC<Props> = ({ financials }) => {
  const [searchQuery, setSearchQuery] = useState('');

  const ledgerItems = financials?.ledger_items || [];
  const filteredLedger = ledgerItems.filter((item) => {
    if (!searchQuery.trim()) return true;
    const q = searchQuery.toLowerCase();
    return (
      item.payment_reference.toLowerCase().includes(q) ||
      (item.payment_purpose && item.payment_purpose.toLowerCase().includes(q)) ||
      item.status.toLowerCase().includes(q)
    );
  });

  return (
    <div className="space-y-6">
      {/* Header */}
      <div className="p-4 rounded-2xl bg-gradient-to-r from-[#131A26] via-[#182232] to-[#131A26] border border-[#1F2937] flex flex-col md:flex-row md:items-center justify-between gap-4">
        <div>
          <div className="flex items-center gap-2">
            <DollarSign className="w-4 h-4 text-[#14B8A6]" />
            <span className="text-xs font-bold uppercase tracking-wider text-[#14B8A6]">
              Financial Accounting & Revenue Reconciliation
            </span>
          </div>
          <h2 className="text-xl font-bold text-white mt-1">
            Financial Analytics & Payment Audit Ledger
          </h2>
          <p className="text-xs text-[#94A3B8] mt-0.5">
            Strict separation between verified collected receipts, prepaid reservations, and pending simulated penalties
          </p>
        </div>

        <div className="px-3 py-1.5 rounded-xl bg-amber-950/60 border border-amber-500/40 text-amber-300 text-xs font-mono">
          Gateway: {financials?.gateway_status || 'PAUSED (ENABLE_RAZORPAY=false)'}
        </div>
      </div>

      {/* Mandatory Financial Disclaimer Notice */}
      <div className="p-4 rounded-2xl bg-slate-900/80 border border-slate-700/60 text-xs flex items-center gap-3">
        <ShieldAlert className="w-5 h-5 text-amber-400 shrink-0" />
        <div className="text-[#94A3B8]">
          <span className="font-bold text-white">Financial Integrity Notice:</span> Active overstay penalties are reported as pending accruals until settled. In accordance with milestone safety instructions, Razorpay live charges are paused (<code className="text-amber-300">ENABLE_RAZORPAY=false</code>).
        </div>
      </div>

      {/* 4 Financial Categorization Cards */}
      <div className="grid grid-cols-1 sm:grid-cols-2 lg:grid-cols-4 gap-4">
        {/* Verified Collected Revenue */}
        <div className="p-5 bg-[#131A26] rounded-2xl border border-emerald-500/30 shadow-xl">
          <div className="flex items-center justify-between">
            <span className="text-[11px] font-bold text-[#94A3B8] uppercase tracking-wider">
              Verified Collected
            </span>
            <CheckCircle2 className="w-4 h-4 text-emerald-400" />
          </div>
          <div className="text-3xl font-extrabold text-emerald-400 mt-2">
            ₹{financials?.verified_collected_revenue ? financials.verified_collected_revenue.toFixed(2) : '0.00'}
          </div>
          <div className="text-[11px] text-emerald-400/80 font-medium mt-1">
            Genuine Settled Receipts
          </div>
        </div>

        {/* Prepaid Reservation Revenue */}
        <div className="p-5 bg-[#131A26] rounded-2xl border border-blue-500/30 shadow-xl">
          <div className="flex items-center justify-between">
            <span className="text-[11px] font-bold text-[#94A3B8] uppercase tracking-wider">
              Prepaid Bookings
            </span>
            <CreditCard className="w-4 h-4 text-blue-400" />
          </div>
          <div className="text-3xl font-extrabold text-blue-400 mt-2">
            ₹{financials?.prepaid_reservation_revenue ? financials.prepaid_reservation_revenue.toFixed(2) : '0.00'}
          </div>
          <div className="text-[11px] text-[#94A3B8] font-medium mt-1">
            Advance Customer Reservations
          </div>
        </div>

        {/* Outstanding Overstay Penalties */}
        <div className="p-5 bg-[#131A26] rounded-2xl border border-amber-500/30 shadow-xl">
          <div className="flex items-center justify-between">
            <span className="text-[11px] font-bold text-[#94A3B8] uppercase tracking-wider">
              Pending Penalties
            </span>
            <AlertOctagon className="w-4 h-4 text-amber-400" />
          </div>
          <div className="text-3xl font-extrabold text-amber-400 mt-2">
            ₹{financials?.outstanding_penalties ? financials.outstanding_penalties.toFixed(2) : '0.00'}
          </div>
          <div className="text-[11px] text-amber-400/80 font-medium mt-1">
            Simulated Overstay Accruals
          </div>
        </div>

        {/* Failed Transactions */}
        <div className="p-5 bg-[#131A26] rounded-2xl border border-red-500/30 shadow-xl">
          <div className="flex items-center justify-between">
            <span className="text-[11px] font-bold text-[#94A3B8] uppercase tracking-wider">
              Failed / Declined
            </span>
            <ArrowDownRight className="w-4 h-4 text-red-400" />
          </div>
          <div className="text-3xl font-extrabold text-red-400 mt-2">
            ₹{financials?.failed_payments_amount ? financials.failed_payments_amount.toFixed(2) : '0.00'}
          </div>
          <div className="text-[11px] text-[#94A3B8] font-medium mt-1">
            Uncollected Gate Debits
          </div>
        </div>
      </div>

      {/* Payment Ledger Table */}
      <div className="bg-[#131A26] rounded-3xl p-6 border border-[#1F2937] shadow-xl">
        <div className="flex flex-col sm:flex-row sm:items-center justify-between gap-4 mb-4">
          <div>
            <h3 className="font-extrabold text-base text-white">Payment Transaction Ledger</h3>
            <p className="text-xs text-[#94A3B8]">Audit-verified payment events and settlement records</p>
          </div>

          <div className="relative w-full sm:w-64">
            <Search className="w-4 h-4 absolute left-3 top-1/2 -translate-y-1/2 text-[#64748B]" />
            <input
              type="text"
              placeholder="Search reference or purpose..."
              value={searchQuery}
              onChange={(e) => setSearchQuery(e.target.value)}
              className="w-full bg-[#101722] border border-[#1F2937] rounded-xl pl-9 pr-3 py-1.5 text-xs text-white placeholder-[#64748B] focus:outline-none focus:border-[#14B8A6]"
            />
          </div>
        </div>

        <div className="overflow-x-auto">
          <table className="w-full text-left text-xs">
            <thead>
              <tr className="border-b border-[#1F2937] text-[#94A3B8] font-semibold">
                <th className="pb-3">Reference ID</th>
                <th className="pb-3">Purpose</th>
                <th className="pb-3">Gateway</th>
                <th className="pb-3">Amount</th>
                <th className="pb-3">Status</th>
                <th className="pb-3 text-right">Timestamp</th>
              </tr>
            </thead>
            <tbody className="divide-y divide-[#1F2937]">
              {filteredLedger.map((item) => (
                <tr key={item.id} className="hover:bg-[#182232]/50 transition-colors">
                  <td className="py-3 font-mono font-bold text-white flex items-center gap-1.5">
                    <FileText className="w-3.5 h-3.5 text-[#14B8A6]" />
                    <span>{item.payment_reference}</span>
                  </td>
                  <td className="py-3 text-[#94A3B8]">
                    <span className="font-semibold text-white">{item.payment_purpose || 'PARKING_FEE'}</span>
                  </td>
                  <td className="py-3 font-mono text-[#64748B]">{item.gateway || 'INTERNAL'}</td>
                  <td className="py-3 font-mono font-bold text-white">₹{item.amount.toFixed(2)}</td>
                  <td className="py-3">
                    <span
                      className={`px-2.5 py-1 rounded-full text-[10px] font-bold border ${
                        item.status === 'SUCCESS'
                          ? 'bg-emerald-950/60 border-emerald-500/30 text-emerald-300'
                          : item.status === 'PENDING'
                          ? 'bg-amber-950/60 border-amber-500/30 text-amber-300'
                          : 'bg-red-950/60 border-red-500/30 text-red-300'
                      }`}
                    >
                      {item.status}
                    </span>
                  </td>
                  <td className="py-3 text-right font-mono text-[#94A3B8]">
                    {item.payment_time ? new Date(item.payment_time).toLocaleString() : 'N/A'}
                  </td>
                </tr>
              ))}
            </tbody>
          </table>
        </div>
      </div>
    </div>
  );
};
