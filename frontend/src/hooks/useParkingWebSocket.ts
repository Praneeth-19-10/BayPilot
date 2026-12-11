import { useEffect, useRef } from 'react';

export interface WSMessage {
  event_id?: string;
  event_type?: string;
  type: string;
  mall_id?: number;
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
}

export function useParkingWebSocket(onMessage: (msg: WSMessage) => void) {
  const wsRef = useRef<WebSocket | null>(null);
  const reconnectTimeoutRef = useRef<any>(null);

  useEffect(() => {
    let isMounted = true;

    function connect() {
      try {
        const ws = new WebSocket('ws://127.0.0.1:8000/ws/parking');
        wsRef.current = ws;

        ws.onopen = () => {
          console.log('[ParkSmart WS] Connected to live parking stream');
        };

        ws.onmessage = (event) => {
          try {
            const data: WSMessage = JSON.parse(event.data);
            if (isMounted) {
              onMessage(data);
            }
          } catch (e) {
            console.error('[ParkSmart WS] Parse error:', e);
          }
        };

        ws.onclose = () => {
          console.log('[ParkSmart WS] Disconnected. Reconnecting in 3s...');
          if (isMounted) {
            reconnectTimeoutRef.current = setTimeout(connect, 3000);
          }
        };

        ws.onerror = (err) => {
          console.warn('[ParkSmart WS] Socket error:', err);
          ws.close();
        };
      } catch (e) {
        console.error('[ParkSmart WS] Connect error:', e);
        if (isMounted) {
          reconnectTimeoutRef.current = setTimeout(connect, 3000);
        }
      }
    }

    connect();

    return () => {
      isMounted = false;
      if (reconnectTimeoutRef.current) clearTimeout(reconnectTimeoutRef.current);
      if (wsRef.current) wsRef.current.close();
    };
  }, [onMessage]);
}
