import * as stylex from '@stylexjs/stylex';
import {CheckboxInput} from '@astryxdesign/core/CheckboxInput';
import type {TorrentFileKind} from '../../api/types';
import {fileKinds} from './fileSelection';

const styles = stylex.create({
  choices: {
    display: 'grid',
    gridTemplateColumns: {
      default: 'repeat(4, minmax(0, 1fr))',
      '@container (15rem <= width < 32rem)': 'repeat(2, minmax(0, 1fr))',
      '@container (width < 15rem)': 'minmax(0, 1fr)',
    },
    columnGap: 8,
  },
});

export function TorrentTypeChoices({value, onChange, disabled}: {
  value: TorrentFileKind[]; onChange: (value: TorrentFileKind[]) => void; disabled?: boolean;
}) {
  return <section role="group" aria-label="File types" {...stylex.props(styles.choices)}>
    {fileKinds.map(kind => <CheckboxInput key={kind.value} label={kind.label} value={value.includes(kind.value)}
      isDisabled={disabled} onChange={checked => onChange(checked ? [...value, kind.value] : value.filter(v => v !== kind.value))} />)}
  </section>;
}
