import {useToast} from '@astryxdesign/core/Toast';
import {useEffect, useImperativeHandle, useState, useSyncExternalStore, type Ref} from 'react';
import {useUploadQueue} from '../components/uploads/uploadQueue';
import {hasPendingShare, hasRememberedUpload} from './idleFiles';

function subscribeStorage(check: () => void) {
  window.addEventListener('storage', check);
  return () => window.removeEventListener('storage', check);
}

// Keep progress renders out of the auth provider. Neither progress nor storage
// changes should reset the inactivity clock or send an activity request.
export function IdleUploadNotice({userId, warning, ref}: {
  userId: string;
  warning: boolean;
  ref: Ref<() => boolean>;
}) {
  const hasFiles = useUploadQueue().some(entry => entry.hasFile);
  const remembered = useSyncExternalStore(subscribeStorage,
    () => warning && !hasFiles && hasRememberedUpload(userId));
  const [shared, setShared] = useState(false);

  useEffect(() => {
    // Cache Storage has no change event. Snapshot before possible suspension
    // and recheck during the warning, including after uploads finish.
    let revision = 0;
    const update = async () => {
      const current = ++revision;
      const pending = await hasPendingShare(userId);
      if (current === revision) setShared(pending);
    };
    void update();
    const timer = warning && !hasFiles ? setInterval(update, 3000) : undefined;
    document.addEventListener('visibilitychange', update);
    return () => {
      revision++;
      clearInterval(timer);
      document.removeEventListener('visibilitychange', update);
    };
  }, [warning, hasFiles, userId]);

  // Re-read synchronous storage at lock even if this tab slept through the warning.
  useImperativeHandle(ref, () => () => hasFiles || shared || hasRememberedUpload(userId),
    [hasFiles, shared, userId]);

  const showToast = useToast();
  const warn = warning && (hasFiles || remembered || shared);
  useEffect(() => {
    if (!warn) return;
    return showToast({
      uniqueID: 'idle-files',
      type: 'error',
      isAutoHide: false,
      body: 'Stash locks within a minute and clears pending uploads and shares. Scroll or press Shift to stay signed in.',
    });
  }, [showToast, warn]);
  return null;
}
