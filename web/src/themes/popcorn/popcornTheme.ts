/**
 * Popcorn’s neutral surfaces and Kozu glass mapped onto Astryx. The neutral theme supplies
 * component behavior and the tokens Popcorn does not override.
 *
 * Regenerate the artifacts with npm --prefix web run theme:build after editing.
 */
import {defineTheme, type TokenValue} from '@astryxdesign/core/theme';
import {neutralTheme} from '@astryxdesign/theme-neutral';
import {popcornIconRegistry} from './icons';

const white = '#FFFFFF';
const graphite = {
  50: '#FAF9F8',
  100: '#F1EFED',
  200: '#E6E2DF',
  300: '#C7C3C2',
  400: '#A5A0A2',
  500: '#777278',
  600: '#59555A',
  700: '#49454A',
  800: '#2B282D',
  900: '#201E22',
  950: '#161517',
} as const;
const lavender = {100: '#EEE8F5', 300: '#D7BFF1', 700: '#614682', 900: '#362941'} as const;
const orange = {100: '#FFEBE2', 300: '#FFB08C', 700: '#8C3F15', 950: '#2B160B'} as const;
const green = {100: '#E0F7DF', 300: '#A7D5A4', 700: '#31672F', 950: '#10210F'} as const;
const rose = {100: '#FFE9EB', 300: '#FEABB5', 700: '#933145', 950: '#301016'} as const;

/** CSS hex colors use a trailing byte for alpha. */
const alpha = (hex: string, opacity: number) =>
  hex + Math.round(opacity * 255).toString(16).padStart(2, '0');

const systemSans = 'system-ui, sans-serif';
const bodyFont = `Inter, ${systemSans}`;
const fieldTokens = {
  '--color-background-surface': 'var(--popcorn-control-well)',
  '--color-border-emphasized': 'var(--kozu-field-edge)',
};

const localTokens: Record<string, TokenValue> = {
  '--kozu-canvas': [graphite[50], graphite[950]],
  '--kozu-surface': [white, graphite[900]],
  '--kozu-subtle': [graphite[100], graphite[800]],
  '--kozu-ink': [graphite[950], graphite[50]],
  '--kozu-secondary': [graphite[600], graphite[300]],
  '--kozu-action': [graphite[800], graphite[50]],
  '--kozu-on-action': [white, graphite[950]],
  '--kozu-tint': [lavender[100], lavender[900]],
  '--kozu-focus': [lavender[700], lavender[300]],
  '--popcorn-selection-ink': [lavender[700], lavender[300]],
  '--kozu-field-edge': graphite[500],
  '--kozu-attention': [orange[700], orange[300]],
  '--kozu-recovery': [green[700], green[300]],
  '--kozu-information': 'var(--popcorn-selection-ink)',
  '--kozu-error': [rose[700], rose[300]],

  // Material fills only. Each surface supplies its blur and enables glass
  // when the background has been checked or prepared for text contrast.
  '--kozu-control-glass': ['rgb(255 255 255 / 42%)', 'rgb(22 21 23 / 34%)'],
  '--kozu-toolbar-glass': ['rgb(255 255 255 / 52%)', 'rgb(22 21 23 / 44%)'],
  '--kozu-overlay-glass': ['rgb(255 255 255 / 70%)', 'rgb(22 21 23 / 60%)'],
  '--kozu-control-blur': '28px',
  '--kozu-overlay-blur': '40px',
  '--kozu-radius-control': '12px',
  '--kozu-radius-panel': '16px',
  '--kozu-radius-sheet': '24px',
  '--kozu-touch-target': '48px',
  '--popcorn-control-height': '44px',

  // Neutral routes solid badges, status dots and banners through these roles.
  '--astryx-theme-neutral-color-status-fill-accent': 'var(--kozu-information)',
  '--astryx-theme-neutral-color-status-fill-success': 'var(--kozu-recovery)',
  '--astryx-theme-neutral-color-status-fill-warning': 'var(--kozu-attention)',
  '--astryx-theme-neutral-color-status-fill-error': 'var(--kozu-error)',
  '--astryx-theme-neutral-color-status-muted-accent': 'var(--kozu-tint)',

  '--popcorn-accent-hover': [graphite[900], graphite[200]],
  '--popcorn-accent-pressed': [graphite[950], graphite[300]],
  '--popcorn-accent-hover-tint': [graphite[950], graphite[300]],
  '--popcorn-progress-track': [graphite[300], graphite[600]],
  '--popcorn-control-well': 'var(--kozu-subtle)',
  '--popcorn-item-size': '0.9375rem',
  '--popcorn-radius-media': '10px',
  '--popcorn-radius-glyph': '10px',
  '--popcorn-media-row-inset': '8px',
  '--popcorn-radius-media-row': 'calc(var(--popcorn-radius-media) + var(--popcorn-media-row-inset))',
  '--popcorn-radius-tag': '8px',
  '--popcorn-radius-progress': '4px',
  '--popcorn-media-hairline': 'transparent',
  '--popcorn-media-placeholder': 'var(--kozu-subtle)',
  '--popcorn-stage': '#000000',
  '--popcorn-media-progress': lavender[300],
  '--popcorn-media-control': alpha(graphite[950], 0.74),
  '--popcorn-media-control-hover': alpha(graphite[950], 0.85),
  '--popcorn-status-connected': 'var(--kozu-recovery)',
  '--popcorn-status-warning': 'var(--kozu-attention)',
  '--popcorn-status-error': 'var(--kozu-error)',
  '--popcorn-status-neutral': [graphite[600], graphite[400]],
  '--popcorn-switch-off': [graphite[600], graphite[400]],
};

export const popcornTheme = defineTheme({
  name: 'popcorn',
  extends: neutralTheme,
  icons: popcornIconRegistry,
  localTokens,

  typography: {
    scale: {base: 14, ratio: 1.2},
    body: {family: 'Inter', fallbacks: systemSans},
    heading: {family: 'Inter', fallbacks: systemSans, weight: 'semibold'},
    code: {family: 'ui-monospace', fallbacks: '"SF Mono", Menlo, Consolas, "Liberation Mono", monospace'},
  },
  motion: {fast: 160, medium: 200, slow: 600, ratio: 0.8},

  tokens: {
    '--color-background-body': 'var(--kozu-canvas)',
    '--color-background-surface': 'var(--kozu-surface)',
    '--color-background-card': 'var(--kozu-surface)',
    '--color-background-popover': 'var(--kozu-surface)',
    '--color-background-muted': 'var(--kozu-subtle)',
    '--color-background-inverted': [graphite[950], graphite[50]],
    '--color-neutral': [alpha(graphite[950], 0.06), alpha(white, 0.10)],
    '--color-overlay': [alpha(graphite[950], 0.45), alpha(graphite[950], 0.72)],
    '--color-overlay-hover': [alpha(graphite[950], 0.04), alpha(white, 0.06)],
    '--color-overlay-pressed': [alpha(graphite[950], 0.05), alpha(white, 0.12)],

    '--color-accent': 'var(--kozu-action)',
    '--color-on-accent': 'var(--kozu-on-action)',
    '--color-accent-muted': 'var(--kozu-tint)',
    '--color-text-accent': 'var(--kozu-action)',
    '--color-icon-accent': 'var(--kozu-action)',
    '--color-text-primary': 'var(--kozu-ink)',
    '--color-text-secondary': 'var(--kozu-secondary)',
    '--color-text-disabled': [graphite[400], graphite[600]],
    '--color-on-dark': graphite[50],
    '--color-on-light': graphite[950],
    '--color-icon-primary': 'var(--kozu-ink)',
    '--color-icon-secondary': 'var(--kozu-secondary)',
    '--color-icon-disabled': [graphite[400], graphite[600]],

    '--color-success': 'var(--kozu-recovery)',
    '--color-success-muted': [green[100], green[950]],
    '--color-on-success': 'var(--kozu-on-action)',
    '--color-warning': 'var(--kozu-attention)',
    '--color-warning-muted': [orange[100], orange[950]],
    '--color-on-warning': 'var(--kozu-on-action)',
    '--color-error': 'var(--kozu-error)',
    '--color-error-muted': [rose[100], rose[950]],
    '--color-on-error': 'var(--kozu-on-action)',
    '--color-text-green': 'var(--kozu-recovery)',
    '--color-text-yellow': 'var(--kozu-attention)',
    '--color-text-red': 'var(--kozu-error)',
    '--color-text-blue': 'var(--kozu-information)',
    '--color-background-gray': 'var(--kozu-subtle)',
    '--color-text-gray': 'var(--kozu-ink)',
    '--color-icon-gray': 'var(--kozu-secondary)',

    '--color-border': [graphite[200], graphite[800]],
    '--color-border-emphasized': [graphite[300], graphite[600]],
    '--color-border-gray': [graphite[200], graphite[700]],
    '--color-skeleton': [graphite[200], graphite[800]],
    '--color-track': 'var(--kozu-subtle)',
    '--color-shadow': [alpha(graphite[950], 0.10), alpha(graphite[950], 0.50)],

    '--radius-inner': '8px',
    '--radius-element': 'var(--kozu-radius-control)',
    '--radius-container': 'var(--kozu-radius-panel)',
    '--radius-page': 'var(--kozu-radius-sheet)',
    '--size-element-sm': '36px',
    '--size-element-md': 'var(--kozu-touch-target)',
    '--size-element-lg': 'var(--kozu-touch-target)',

    '--focus-outline-width': '2px',
    '--focus-outline-style': 'solid',
    '--focus-outline-color': 'var(--kozu-focus)',
    '--focus-outline-offset': '3px',

    '--font-family-body': bodyFont,
    '--font-family-heading': bodyFont,
    '--text-display-1-size': '3rem',
    '--text-display-1-leading': '1.1667',
    '--text-display-2-size': '2rem',
    '--text-display-2-leading': '1.1875',
    '--text-display-3-size': '2rem',
    '--text-display-3-weight': '600',
    '--text-display-3-leading': '1.1875',
    '--text-heading-1-size': '2rem',
    '--text-heading-1-weight': '720',
    '--text-heading-1-leading': '1.15',
    '--text-heading-2-size': '1.375rem',
    '--text-heading-2-weight': '680',
    '--text-heading-2-leading': '1.25',
    '--text-heading-3-size': '1.25rem',
    '--text-heading-3-weight': '660',
    '--text-heading-3-leading': '1.3',
    '--text-heading-4-size': '1rem',
    '--text-heading-4-weight': '640',
    '--text-heading-4-leading': '1.375',
    '--text-body-size': '1rem',
    '--text-body-leading': '1.5',
    '--text-large-size': '1.5rem',
    '--text-large-leading': '1.16',
    '--text-label-size': '0.875rem',
    '--text-label-weight': '550',
    '--text-label-leading': '1.4286',
    '--text-supporting-size': '0.875rem',
    '--text-supporting-leading': '1.5',
    '--text-code-size': '0.75rem',
    '--text-code-leading': '1.5',

    '--shadow-low': '0 1px 2px light-dark(#1615170f, #00000066)',
  },

  components: {
    heading: {
      'level:1': {letterSpacing: '-0.035em'},
      'level:2': {letterSpacing: '-0.025em'},
      'level:3': {letterSpacing: '-0.02em'},
    },
    button: {
      base: {fontWeight: '600'},
      'variant:primary': {
        '--color-overlay-hover': 'var(--popcorn-accent-hover)',
        '--color-overlay-pressed': 'var(--popcorn-accent-pressed)',
      },
      'variant:secondary': {
        backgroundColor: 'var(--popcorn-control-well)',
        color: 'var(--color-text-primary)',
      },
      'variant:ghost': {color: 'var(--color-text-primary)'},
      'variant:destructive': {
        '--color-overlay-hover': 'light-dark(#8c3f1514, #ffb08c14)',
        '--color-overlay-pressed': 'light-dark(#8c3f1524, #ffb08c24)',
      },
    },
    'text-input': {base: fieldTokens},
    'text-area': {base: fieldTokens},
    selector: {'variant:input': fieldTokens},
    'side-nav-item': {
      base: {color: 'var(--color-text-secondary)', fontWeight: '500', gap: 'var(--spacing-3)'},
      selected: {color: 'var(--kozu-ink)', fontWeight: '600'},
    },
    tab: {
      base: {borderRadius: 'var(--kozu-radius-control)'},
      selected: {
        backgroundColor: 'var(--kozu-action)',
        color: 'var(--kozu-on-action)',
        '--color-overlay-hover': 'var(--popcorn-accent-hover)',
        '--color-overlay-pressed': 'var(--popcorn-accent-pressed)',
      },
    },
    'segmented-control-item': {
      selected: {backgroundColor: 'var(--kozu-action)', color: 'var(--kozu-on-action)'},
    },
    'tab-indicator': {
      selected: {backgroundColor: 'transparent'},
    },
    card: {
      base: {borderRadius: 'var(--radius-container)', boxShadow: 'none'},
    },
    dialog: {
      'variant:standard': {borderRadius: 'var(--kozu-radius-sheet)'},
    },
    badge: {
      base: {borderRadius: 'var(--popcorn-radius-tag)'},
    },
    'collapsible-trigger': {
      base: {minHeight: 'var(--size-element-md)'},
    },
    switch: {
      base: {
        '--color-background-gray': 'var(--color-background-muted)',
        boxShadow: 'inset 0 0 0 2px var(--popcorn-switch-off)',
      },
      checked: {
        boxShadow: 'none',
        '--color-tint-hover': 'var(--popcorn-accent-hover-tint)',
      },
    },
    'switch-thumb': {
      base: {'--color-background-surface': 'var(--popcorn-switch-off)'},
      checked: {'--color-background-surface': 'var(--color-on-accent)'},
    },
    'checkbox-indicator': {
      base: {'--color-border-emphasized': 'var(--popcorn-switch-off)', width: '20px', height: '20px', borderRadius: '5px'},
      checked: {'--color-tint-hover': 'var(--popcorn-accent-hover-tint)'},
    },
    'radio-indicator': {
      base: {'--color-border-emphasized': 'var(--popcorn-switch-off)'},
      checked: {'--color-tint-hover': 'var(--popcorn-accent-hover-tint)'},
    },
    'status-dot': {
      'variant:neutral': {backgroundColor: 'var(--popcorn-status-neutral)'},
    },
    'progress-bar': {
      'variant:accent': {'--color-background-muted': 'var(--popcorn-progress-track)'},
    },
    'progress-bar-track': {base: {borderRadius: 'var(--popcorn-radius-progress)'}},
    'progress-bar-fill': {base: {borderRadius: 'var(--popcorn-radius-progress)'}},
  },

  // MediaTheme substitutes white or dark ink for the accent over an image.
  // Keeping the hover and pressed fills on the same ramp preserves its labels.
  onDark: {
    tokens: {
      '--color-on-accent': 'var(--color-on-light)',
      '--popcorn-accent-hover': graphite[200],
      '--popcorn-accent-pressed': graphite[300],
      '--popcorn-accent-hover-tint': graphite[950],
    },
  },
  onLight: {
    tokens: {
      '--color-on-accent': 'var(--color-on-dark)',
      '--popcorn-accent-hover': graphite[800],
      '--popcorn-accent-pressed': graphite[700],
      '--popcorn-accent-hover-tint': white,
    },
  },

  adaptations: {
    widthBreakpoints: {sm: 640, md: 800, lg: 1024, xl: 1280, '2xl': 1536},
    rules: [
      {
        when: {pointer: 'coarse'},
        value: {tokens: {'--size-element-sm': 'var(--kozu-touch-target)'}},
      },
    ],
  },
});
