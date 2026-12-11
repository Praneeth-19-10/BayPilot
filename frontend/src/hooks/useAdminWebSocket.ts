import { useEffect, useRef, useState } from 'react';

export interface AdminWSMessage {
  event_id?: string;
  event_type?: string;
  type: string;
  legacy_type?: string;
  scope?: string;
  mall_id?: number | null;
  slot_id?: number;
  slot_code?: string;
  floor_id?: number;
  physical_occupancy_status?: string;
  physical_status?: string;
  previous_status?: string;
  reservation_status?: string;
  is_reserved?: boolean;
  reservation_id?: number;
  session_id?: number;
  barrier_open?: boolean;
  timestamp?: string;
  reaped?: number;
  recovered?: number;
  active_count?: number;
  overstay_count?: number;
  message?: string;
  code?: string;
}

export type ConnectionStatus = 'connecting' | 'connected' | 'disconnected' | 'denied';

export function useAdminWebSocket(
  mallId: number | null,
  onMessage: (msg: AdminWSMessage) => void,
  onReconnect?: (subscribedMallId: number | null) => void
) {
  const [status, setStatus] = useState<ConnectionStatus>('connecting');
  const [scopeLabel, setScopeLabel] = useState<string>(
    mallId !== null ? `FACILITY_${mallId}` : 'ALL_FACILITIES'
  );
  const wsRef = useRef<WebSocket | null>(null);
  const reconnectTimeoutRef = useRef<any>(null);
  const hadConnectionLossRef = useRef<boolean>(false);
  const onMessageRef = useRef(onMessage);
  const onReconnectRef = useRef(onReconnect);

  useEffect(() => {
    onMessageRef.current = onMessage;
  }, [onMessage]);

  useEffect(() => {
    onReconnectRef.current = onReconnect;
  }, [onReconnect]);

  useEffect(() => {
    let isMounted = true;
    let manualClose = false;

    function connect() {
      const token = localStorage.getItem('parksmart_token');
      if (!token) {
        setStatus('denied');
        return;
      }

      try {
        // Send ONLY mall_id in URL query string; send JWT securely in-band via AUTHENTICATE frame
        // so credentials never appear in browser history, DevTools URL bars, or proxy/server access logs.
        const params = new URLSearchParams();
        if (mallId !== null && mallId !== undefined) {
          params.append('mall_id', String(mallId));
        }

        const qs = params.toString();
        const wsUrl = qs ? `ws://127.0.0.1:8000/ws/admin?${qs}` : 'ws://127.0.0.1:8000/ws/admin';
        const ws = new WebSocket(wsUrl);
        wsRef.current = ws;
        setStatus('connecting');
        setScopeLabel(mallId !== null ? `FACILITY_${mallId}` : 'ALL_FACILITIES');

        ws.onopen = () => {
          if (!isMounted) return;
          ws.send(
            JSON.stringify({
              type: 'AUTHENTICATE',
              token,
              mall_id: mallId,
            })
          );
        };

        ws.onmessage = (event) => {
          if (!isMounted) return;
          try {
            const data: AdminWSMessage = JSON.parse(event.data);
            if (data.type === 'CONNECTION_ESTABLISHED' || data.event_type === 'CONNECTION_ESTABLISHED') {
              setStatus('connected');
              if (data.scope) {
                setScopeLabel(data.scope);
              }
              console.log(`[ParkSmart Admin WS] Authenticated & scoped (${data.scope || (mallId ?? 'ALL')})`);
              if (hadConnectionLossRef.current) {
                hadConnectionLossRef.current = false;
                onReconnectRef.current?.(mallId);
              }
              return;
            }
            onMessageRef.current(data);
          } catch (e) {
            console.error('[ParkSmart Admin WS] Parse error:', e);
          }
        };

        ws.onclose = (event) => {
          if (manualClose || !isMounted) return;
          console.log(`[ParkSmart Admin WS] Disconnected (code=${event.code}, reason=${event.reason}).`);
          if (event.code === 1008) {
            setStatus('denied');
            console.warn('[ParkSmart Admin WS] Connection rejected due to policy violation / unauthorized.');
          } else {
            hadConnectionLossRef.current = true;
            setStatus('disconnected');
            reconnectTimeoutRef.current = setTimeout(connect, 3000);
          }
        };

        ws.onerror = (err) => {
          console.warn('[ParkSmart Admin WS] Socket error:', err);
          ws.close();
        };
      } catch (e) {
        console.error('[ParkSmart Admin WS] Connect error:', e);
        if (isMounted && !manualClose) {
          hadConnectionLossRef.current = true;
          setStatus('disconnected');
          reconnectTimeoutRef.current = setTimeout(connect, 3000);
        }
      }
    }

    connect();

    return () => {
      isMounted = false;
      manualClose = true;
      if (reconnectTimeoutRef.current) clearTimeout(reconnectTimeoutRef.current);
      if (wsRef.current) {
        wsRef.current.close();
        wsRef.current = null;
      }
    };
  }, [mallId]);

  return { status, scopeLabel };
}
