// Draws each chart from the table that follows it on the page, so the chart and the table always
// show the same numbers and every value stays readable without the chart.
// A table opts in with data-chart="bar|line" and data-canvas="<canvas id>"; its first column is the
// label and every <th data-series="Name"> column is one series.

const style = getComputedStyle(document.documentElement);
const token = (name) => style.getPropertyValue(name).trim();
// Categorical slots in fixed order (validated palette, light mode); text stays in text colours.
const SERIES_COLORS = [token('--series-1'), token('--series-2')];
const TEXT = token('--muted');
const GRID = token('--line');

function readTable(table) {
  const headers = [...table.tHead.rows[0].cells];
  const series = headers
    .map((th, column) => ({ name: th.dataset.series, column }))
    .filter((s) => s.name);
  const rows = [...table.tBodies[0].rows];
  return {
    labels: rows.map((row) => row.cells[0].textContent.trim()),
    series: series.map((s) => ({
      name: s.name,
      values: rows.map((row) => Number(row.cells[s.column].textContent)),
    })),
  };
}

function axis(unit, extra = {}) {
  return {
    min: 0,
    max: 100,
    grid: { color: GRID },
    border: { display: false },
    ticks: { color: TEXT, callback: (v) => `${v}${unit}` },
    ...extra,
  };
}

function barChart(canvas, data, unit) {
  // Horizontal bars, one per row: the box grows with the number of subjects.
  canvas.parentElement.style.height = `${data.labels.length * 36 + 48}px`;
  const [series] = data.series;
  return new Chart(canvas, {
    type: 'bar',
    data: {
      labels: data.labels,
      datasets: [{
        label: series.name,
        data: series.values,
        backgroundColor: SERIES_COLORS[0],
        borderRadius: 4,
        borderSkipped: 'start',
        maxBarThickness: 18,
      }],
    },
    options: {
      indexAxis: 'y',
      maintainAspectRatio: false,
      animation: false,
      scales: {
        x: axis(unit),
        y: { grid: { display: false }, border: { display: false }, ticks: { color: TEXT } },
      },
      plugins: {
        legend: { display: false }, // one series: the axis says what it is
        tooltip: { callbacks: { label: (c) => `${series.name}: ${c.parsed.x}${unit}` } },
      },
    },
  });
}

function lineChart(canvas, data, unit) {
  canvas.parentElement.style.height = '320px';
  return new Chart(canvas, {
    type: 'line',
    data: {
      labels: data.labels,
      datasets: data.series.map((s, i) => ({
        label: s.name,
        data: s.values,
        borderColor: SERIES_COLORS[i],
        backgroundColor: SERIES_COLORS[i],
        borderWidth: 2,
        pointRadius: 4,
        pointHoverRadius: 6,
        pointBorderColor: '#fff',
        pointBorderWidth: 2,
      })),
    },
    options: {
      maintainAspectRatio: false,
      animation: false,
      interaction: { mode: 'index', intersect: false },
      scales: {
        x: { grid: { display: false }, border: { display: false }, ticks: { color: TEXT } },
        y: axis(unit),
      },
      plugins: {
        legend: { position: 'top', align: 'start', labels: { color: TEXT, usePointStyle: true, boxHeight: 8 } },
        tooltip: { callbacks: { label: (c) => `${c.dataset.label}: ${c.parsed.y}${unit}` } },
      },
    },
  });
}

if (typeof Chart === 'undefined') {
  // The tables still carry every number.
  console.warn('Chart.js did not load; showing tables only.');
} else {
  Chart.defaults.font.family = style.fontFamily;
  for (const table of document.querySelectorAll('table[data-chart]')) {
    const canvas = document.getElementById(table.dataset.canvas);
    const data = readTable(table);
    if (!canvas || data.labels.length === 0) continue;
    const unit = table.dataset.unit ?? '';
    if (table.dataset.chart === 'bar') barChart(canvas, data, unit);
    if (table.dataset.chart === 'line') lineChart(canvas, data, unit);
  }
}
