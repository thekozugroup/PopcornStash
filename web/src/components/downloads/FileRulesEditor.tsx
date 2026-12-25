import * as stylex from '@stylexjs/stylex';
import {Button} from '@astryxdesign/core/Button';
import {CheckboxInput} from '@astryxdesign/core/CheckboxInput';
import {HStack, VStack} from '@astryxdesign/core/Layout';
import {Selector} from '@astryxdesign/core/Selector';
import {Text} from '@astryxdesign/core/Text';
import {TextInput} from '@astryxdesign/core/TextInput';
import {ChevronDown, ChevronUp} from 'lucide-react';
import {useId, useRef, useState, type RefCallback} from 'react';
import {sizePreview, type FileRuleDraft, type FileRuleError} from './fileRules';

const styles = stylex.create({
  names: {display: 'grid', gridTemplateColumns: 'repeat(auto-fit, minmax(min(100%, 14rem), 1fr))', gap: 8},
});

// Astryx forwards the input ref, but does not expose inputMode as a prop.
function decimalKeyboard(input: HTMLInputElement | null) {
  if (input) input.inputMode = 'decimal';
}

export function FileRulesEditor({value, onChange, onFilter, onDiscard, disabled, pending, noTypes, error, filterTarget}: {
  filterTarget: RefCallback<HTMLElement>;
  value: FileRuleDraft; onChange: (value: FileRuleDraft) => void; onFilter: () => FileRuleError['field'] | undefined;
  onDiscard: () => void;
  error?: FileRuleError;
  disabled: boolean; pending: boolean; noTypes: boolean;
}) {
  const [namesOpen, setNamesOpen] = useState(Boolean(value.include || value.exclude));
  const [confirmed, setConfirmed] = useState(false);
  const nameToggle = useRef<HTMLButtonElement>(null);
  const preview = sizePreview(value);
  const needsConfirmation = preview.ambiguous && !confirmed;
  const sizeHint = useId();
  const filterHint = useId();
  const Chevron = namesOpen ? ChevronUp : ChevronDown;
  const field = (key: keyof FileRuleDraft, next: string) => {
    if (key === 'minimum' || key === 'maximum' || key === 'unit') setConfirmed(false);
    onChange({...value, enabled: true, [key]: next});
  };
  const status = (key: FileRuleError['field']) => error?.field === key ? {type: 'error' as const, message: error.error} : undefined;
  function filter() {
    const invalid = onFilter();
    if (invalid === 'include' || invalid === 'exclude') setNamesOpen(true);
  }
  return <VStack gap={2}>
    <div className="torrent-size-fields">
      <TextInput ref={decimalKeyboard} statusVariant="detached" status={status('minimum')} label="Minimum size" placeholder="Any" value={value.minimum} onChange={v => field('minimum', v)} isDisabled={disabled} width="100%" />
      <TextInput ref={decimalKeyboard} statusVariant="detached" status={status('maximum')} label="Maximum size" placeholder="Any" value={value.maximum} onChange={v => field('maximum', v)} isDisabled={disabled} width="100%" />
      <Selector label="Unit" value={value.unit} onChange={v => field('unit', v)} options={[{value: 'MB', label: 'MB'}, {value: 'GB', label: 'GB'}]} isDisabled={disabled} width="100%" />
    </div>
    <Text id={sizeHint} as="p" type="supporting" color="secondary" role="status">
      A comma or period marks decimals. Enter 1000 for one thousand.
      {preview.ambiguous && ' Confirm the size before filtering.'}
      {preview.text && !preview.ambiguous && ` Filter by ${preview.text}.`}
    </Text>
    {preview.ambiguous && <CheckboxInput ref={needsConfirmation ? filterTarget : undefined}
      label={`Use ${preview.text}`} aria-describedby={sizeHint} value={confirmed} isDisabled={disabled}
      onChange={checked => {
        setConfirmed(checked);
        if (!checked) onChange(value);
      }} />}
    <HStack gap={2} wrap="wrap">
      <Button ref={needsConfirmation ? undefined : filterTarget} label="Filter" variant="secondary" isDisabled={disabled || needsConfirmation}
        onClick={filter} aria-describedby={`${sizeHint} ${filterHint}`} />
      <Button ref={nameToggle} label={!namesOpen && (value.include || value.exclude) ? 'Name filters (on)' : 'Name filters'}
        icon={<Chevron size={16} />} variant="ghost" aria-expanded={namesOpen} isDisabled={disabled} onClick={() => setNamesOpen(!namesOpen)} />
      {pending && <Button label="Discard filter changes" variant="ghost" isDisabled={disabled} onClick={() => {
        setConfirmed(false);
        onDiscard();
        nameToggle.current?.focus();
      }} />}
    </HStack>
    <Text id={filterHint} as="p" type="supporting" color="secondary" role="status">
      {noTypes ? 'No types selected. Filter will clear all choices. You can then pick individual files.'
        : pending ? 'Filter selects matches across the whole torrent. Discard filter changes to keep your choices.'
        : 'Filter replaces manual choices with matches from the whole torrent.'}
    </Text>
    {namesOpen &&
      <VStack gap={2}>
        <div {...stylex.props(styles.names)}>
          <TextInput status={status('include')} label="Name contains" placeholder="Any name" value={value.include} onChange={v => field('include', v)} isDisabled={disabled} width="100%" />
          <TextInput status={status('exclude')} label="Name excludes" placeholder="sample, trailer" value={value.exclude} onChange={v => field('exclude', v)} isDisabled={disabled} width="100%" />
        </div>
        <Text as="p" type="supporting" color="secondary">Names match files or folders. Separate alternatives with commas.</Text>
      </VStack>}
  </VStack>;
}
