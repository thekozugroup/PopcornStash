import {Check} from 'lucide-react';
import type {ReactNode} from 'react';
import './SuccessMessage.css';

/** Use only after a user-initiated change has been confirmed by the server. */
export function SuccessMessage({children}: {children: ReactNode}) {
  return (
    <span className="popcorn-success-message">
      <Check aria-hidden="true" size={18} strokeWidth={2} />
      <span>{children}</span>
    </span>
  );
}
