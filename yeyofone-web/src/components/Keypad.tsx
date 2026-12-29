const KEYS = ["1", "2", "3", "4", "5", "6", "7", "8", "9", "*", "0", "#"];

export default function Keypad({ onKey }: { onKey: (key: string) => void }) {
  return (
    <div className="grid grid-cols-3 gap-2">
      {KEYS.map((key) => (
        <button
          key={key}
          type="button"
          onClick={() => onKey(key)}
          className="h-14 rounded-2xl bg-white text-xl font-bold text-navy shadow-sm hover:bg-[#eeeef8]"
        >
          {key}
        </button>
      ))}
    </div>
  );
}
