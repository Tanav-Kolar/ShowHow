import test from 'node:test';
import assert from 'node:assert/strict';
import { snapColour, regionOf, templateCaption } from '../web/js/descriptors.js';

test('colours snap to the nearest named colour', () => {
  const cases = [
    [[47, 91, 234], 'blue'], [[201, 74, 18], 'orange'], [[217, 48, 37], 'red'], [[28, 28, 30], 'black'],
    [[95, 99, 104], 'grey'], [[255, 255, 255], 'white'], [[31, 143, 95], 'green'], [[123, 75, 196], 'purple'],
    [[245, 158, 11], 'orange'], [[250, 204, 21], 'yellow']
  ];
  for (const [rgb, want] of cases) assert.equal(snapColour(rgb), want, rgb.join(','));
});

test('regions come from a 3x3 grid over the phone', () => {
  const box = { left: 0, top: 0, width: 360, height: 720 };
  assert.equal(regionOf(58, 106, box), 'top-left');
  assert.equal(regionOf(301, 106, box), 'top-right');
  assert.equal(regionOf(180, 360, box), 'centre');
  assert.equal(regionOf(180, 700, box), 'bottom');
  assert.equal(regionOf(340, 700, box), 'bottom-right');
  assert.equal(regionOf(10, 360, box), 'left');
});

test('template captions follow the spec wording in English and Hindi', () => {
  const d = { region: 'bottom-right', colour: 'blue', icon: 'send-arrow' };
  assert.equal(templateCaption(d, 'en'), 'Bottom right, tap the blue send arrow');
  assert.equal(templateCaption(d, 'hi'), 'नीचे दाईं तरफ़, नीले भेजने का तीर पर दबाइए');
});

test('a named element includes its visible name', () => {
  assert.equal(templateCaption({ region: 'top', colour: 'white', icon: 'contact' }, 'en', 'Priya'), 'Top, tap the white name "Priya"');
  assert.equal(templateCaption({ region: 'top-left', colour: 'white', icon: '' }, 'en', '8:00 AM'), 'Top left, tap the white "8:00 AM"');
});
