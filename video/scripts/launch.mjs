// The first fourteen videos, one a day, for docs/LAUNCH.md: days 1, 4 and 9 are parts 1 to 3 of the
// series, day 6 is a "guess", day 13 repeats whichever format did best. Nothing is posted from here.
//   node scripts/launch.mjs            what goes on which day, as a table
//   node scripts/launch.mjs --render   renders what is missing, then collects out/launch/day-NN.mp4,
//                                      the covers, and plan.md with hooks, posts and the narration
import { spawnSync } from 'node:child_process';
import { copyFileSync, existsSync, mkdirSync, writeFileSync } from 'node:fs';
import { parseArgs } from 'node:util';

import { SERIES, script } from '../src/series.ts';
import { story } from '../src/story.ts';
import { TEXT, post } from '../src/text.ts';
import { eventsOf, plan } from './plan.mjs';

/** A template of plan.mjs, or a part of the series. */
export const DAYS = [
  { part: 1 }, { template: 'event' }, { template: 'counter' }, { part: 2 }, { template: 'traps' }, { template: 'guess' }, { template: 'top3' },
  { template: 'split' }, { part: 3 }, { template: 'volume' }, { template: 'pulse' }, { template: 'timelapse' }, { template: 'guess', repeat: true }, { template: 'event' },
];

const name = (number) => `pulse-${String(number).padStart(3, '0')}`;

/** The words on the first seconds of a video. */
function hook(job, lang) {
  if (job.template === 'event') return story(job.props.event, job.props.variant, lang).hook;
  const { hooks } = TEXT[lang][job.template];
  return hooks[job.props.variant % hooks.length];
}

/** The video of every day: the first of its template by number whose events were not shown yet. */
export function launch(lang = 'ru', jobs = plan(lang)) {
  const shown = new Set();
  return DAYS.map((day, i) => {
    if (day.part) {
      const episode = SERIES[lang][day.part - 1];
      return { day: i + 1, ...day, file: `series/${lang}/${episode.slug}`, hook: episode.beats[0].text, caption: episode.caption };
    }
    const k = jobs.findIndex((job) => job.template === day.template && !eventsOf(job).some((e) => shown.has(e.id)));
    if (k < 0) throw new Error(`day ${i + 1}: no ${day.template} left with fresh events`);
    for (const e of eventsOf(jobs[k])) shown.add(e.id);
    return { day: i + 1, ...day, number: k + 1, events: eventsOf(jobs[k]).map((e) => e.id), file: name(k + 1), hook: hook(jobs[k], lang), caption: jobs[k].caption };
  });
}

const line = (text) => text.replace(/\s*\n\s*/g, ' ');

/** The plan to post from, day by day. */
export function sheet(rows) {
  const best = 'Если к этому дню другой формат досмотрели лучше, возьми следующий номер этого формата из `schedule.csv`.';
  return [
    '# 14 роликов запуска\n',
    'Один ролик в день, что делать кроме него: `docs/LAUNCH.md`. Звук выбираешь в TikTok сам, в файлах его нет. Ссылка в профиле с меткой `?utm_source=tiktok`.\n',
    ...rows.map((r) => [
      `## День ${r.day}: ${r.part ? `серия, часть ${r.part}` : line(r.hook)}\n`,
      `Файл \`day-${String(r.day).padStart(2, '0')}.mp4\`. На экране сначала: «${line(r.hook)}»\n`,
      ...(r.repeat ? [`${best}\n`] : []),
      `Описание:\n\n\`\`\`\n${post('ru', r.caption)}\n\`\`\`\n`,
      ...(r.part ? [`Начитай своим голосом:\n\n${script(SERIES.ru[r.part - 1], 'ru').replace(/^#/gm, '###')}\n`] : []),
    ].join('\n')),
  ].join('\n');
}

if (import.meta.url === `file://${process.argv[1]}`) {
  const { values } = parseArgs({ options: { render: { type: 'boolean', default: false } } });
  const rows = launch();
  for (const r of rows) console.log(`${String(r.day).padStart(2)}  ${r.file.padEnd(22)} ${(r.template ?? 'series').padEnd(10)} ${line(r.hook)}`);
  if (values.render) {
    const run = (args) => {
      if (spawnSync('node', args, { cwd: new URL('..', import.meta.url).pathname, stdio: 'inherit' }).status !== 0) throw new Error(args.join(' '));
    };
    const out = new URL('../out/', import.meta.url).pathname;
    for (const r of rows) if (r.part && !existsSync(`${out}${r.file}.mp4`)) run(['scripts/series.mjs', '--lang', 'ru', '--part', String(r.part)]);
    // render.mjs skips what it has rendered already
    run(['scripts/render.mjs', '--only', rows.filter((r) => r.number).map((r) => r.number).join(',')]);
    mkdirSync(`${out}launch`, { recursive: true });
    for (const r of rows) {
      const to = `${out}launch/day-${String(r.day).padStart(2, '0')}`;
      for (const ext of ['mp4', 'jpg']) if (existsSync(`${out}${r.file}.${ext}`)) copyFileSync(`${out}${r.file}.${ext}`, `${to}.${ext}`);
    }
    writeFileSync(`${out}launch/plan.md`, sheet(rows));
    console.log('out/launch is ready: 14 videos and plan.md');
  }
}
