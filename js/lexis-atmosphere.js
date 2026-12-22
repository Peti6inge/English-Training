const PALETTES = {
  dawn: {
    winter: ["#1B2A41", "#4A6FA5", "#C9D6E8"],
    spring: ["#2C4A3E", "#6B9F78", "#E4F0D9"],
    summer: ["#3D2B1F", "#C47A3A", "#F3D5A5"],
    autumn: ["#2E1F18", "#A65D3F", "#E8C39E"],
  },
  day: {
    winter: ["#6B8CAE", "#A8C0D6", "#E8EEF4"],
    spring: ["#5E8F6B", "#A3C9A8", "#F0F5EC"],
    summer: ["#3E7EA6", "#7EB6D4", "#EAF4FA"],
    autumn: ["#8B6B4A", "#C4A574", "#F3E8D8"],
  },
  dusk: {
    winter: ["#1A2233", "#3D4F6F", "#8FA3C1"],
    spring: ["#24352C", "#4F735C", "#A8C4AE"],
    summer: ["#2A1E2E", "#7A4E5C", "#D4A28A"],
    autumn: ["#261810", "#6E3B28", "#C9895A"],
  },
  night: {
    winter: ["#070B14", "#121C2E", "#2A3A55"],
    spring: ["#0A120F", "#15251C", "#2C4034"],
    summer: ["#0B0E18", "#171F33", "#2E3A55"],
    autumn: ["#0C0A0A", "#1A1412", "#3A2A22"],
  },
};

function getDayPart(date = new Date()) {
  const hour = date.getHours();
  if (hour >= 5 && hour < 8) return "dawn";
  if (hour >= 8 && hour < 18) return "day";
  if (hour >= 18 && hour < 21) return "dusk";
  return "night";
}

function getSeason(date = new Date()) {
  const month = date.getMonth();
  if (month === 11 || month <= 1) return "winter";
  if (month >= 2 && month <= 4) return "spring";
  if (month >= 5 && month <= 7) return "summer";
  return "autumn";
}

export function lexisAtmosphereGradient(date = new Date()) {
  const dayPart = getDayPart(date);
  const season = getSeason(date);
  const [c0, c1, c2] = PALETTES[dayPart][season];
  return `linear-gradient(165deg, ${c0} 0%, ${c1} 48%, ${c2} 100%)`;
}

export function lexisStatusStyle(date = new Date()) {
  const dayPart = getDayPart(date);
  return dayPart === "day" || dayPart === "dawn" ? "dark" : "light";
}