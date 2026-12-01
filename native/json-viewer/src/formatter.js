import {format, applyEdits} from 'jsonc-parser';
// Microsoft's formatter edits whitespace only, preserving numeric and string tokens.
window.formatJsonSource = source => applyEdits(source, format(source, undefined, {
  insertSpaces: true, tabSize: 2, eol: '\n',
}));
