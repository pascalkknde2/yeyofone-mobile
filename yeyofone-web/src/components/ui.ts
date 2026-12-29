export const input =
  "w-full rounded-2xl border border-transparent bg-[#eeeef8] px-4 py-2.5 text-base outline-none focus:border-navy focus:bg-white";
export const primary =
  "rounded-full bg-navy px-5 py-2.5 font-medium text-white hover:bg-navy/90 disabled:opacity-50";
export const secondary =
  "rounded-full bg-[#eeeef8] px-4 py-2 text-sm font-medium text-navy hover:bg-[#e2e2f3] disabled:opacity-50";
export const card = "rounded-3xl bg-panel";
export const heading = "text-2xl font-extrabold tracking-tight text-navy";

/** The soft middle column and the white area beside it. See the grid in PhoneApp. */
export const listPane =
  "bg-panel p-4 lg:col-start-1 lg:row-span-2 lg:row-start-1 lg:overflow-y-auto lg:rounded-[3rem] lg:p-6 lg:pt-10";
export const detailPane = "min-w-0 space-y-6 p-4 lg:col-start-2 lg:row-start-2 lg:overflow-y-auto lg:px-12 lg:pb-10";
/** For pages without a list panel. */
export const widePane = "min-w-0 space-y-6 p-4 lg:col-span-2 lg:col-start-1 lg:row-start-2 lg:overflow-y-auto lg:px-10 lg:pb-10";

export const rowClass = (selected: boolean) =>
  `flex w-full items-center gap-4 rounded-2xl px-4 py-3 text-left ${selected ? "bg-white shadow-sm" : "hover:bg-white/60"}`;

export const clock = (seconds: number) =>
  `${Math.floor(seconds / 60)}:${String(seconds % 60).padStart(2, "0")}`;
