import { useEffect, useLayoutEffect, useRef, useState, type CSSProperties } from 'react';

/** 下拉选项：与原生的 <option> 一一对应。 */
export interface SlideSelectOption {
  value: string;
  /** 显示文字。省略时用 value。 */
  label?: string;
  /** 分组标题（对应 <optgroup label>）。不填表示不属于任何分组。 */
  group?: string;
  /** 占位提示项：灰斜体、不可选（对应 <option disabled>）。 */
  disabled?: boolean;
  /** 悬停提示（对应 <option title>）。 */
  title?: string;
}

interface SlideSelectProps {
  value: string;
  options: SlideSelectOption[];
  onChange: (value: string) => void;
  /** 触发框上的类名（沿用原有 .machine-select / .slot-select / .periph-select 等）。 */
  className?: string;
  /** 触发框上的内联样式（沿用原 <select> 上的 style，如 width）。 */
  style?: CSSProperties;
  /** 触发框上的 id，保留 label 的 for= 关联。 */
  id?: string;
  disabled?: boolean;
  /** 无障碍标签（对应 aria-label）。 */
  ariaLabel?: string;
  /** 触发框的悬停提示（对应 title）。 */
  title?: string;
}

/** 弹出层最大高度（px）。超出在层内滚动。 */
const MENU_MAX_HEIGHT = 320;

/** 弹出层与触发框之间的间隙（px）。 */
const GAP = 6;

/**
 * 带滑动展开动效的下拉菜单。
 *
 * 原生 <select> 的弹出层由浏览器/系统绘制，没法加过渡动画。这里改成自绘浮层：
 * 展开时淡入 + 从触发框一侧垂直滑入，收起时淡出 + 反向滑出 —— 参数与安卓
 * SlideMenuPopup 对齐（淡入 120ms / 滑入 180ms ease-out / 淡出 110ms / 滑出 140ms）。
 *
 * 定位：浮层左边缘贴住触发框左边缘，宽取触发框宽度；优先向下弹，下方放不下
 * 且上方空间更大时向上弹。展开方向会影响滑入的起点（从上沿还是下沿滑入）。
 */
export function SlideSelect({
  value,
  options,
  onChange,
  className = '',
  style,
  id,
  disabled = false,
  ariaLabel,
  title,
}: SlideSelectProps) {
  const [open, setOpen] = useState(false);
  /** 动画结束前保持浮层在树上（否则收起动画没法播完）。 */
  const [mounted, setMounted] = useState(false);
  /** 浮层定位（fixed 坐标，相对视口）。 */
  const [pos, setPos] = useState<{ left: number; top: number; width: number; maxHeight: number } | null>(null);
  /** 是否向上弹 —— 决定滑入起点与 CSS 类。 */
  const [openUp, setOpenUp] = useState(false);
  /** 动画阶段：enter / open / exit。由 open + mounted 派生出的显式布尔量控制。 */
  const [visible, setVisible] = useState(false);

  const triggerRef = useRef<HTMLButtonElement>(null);
  const menuRef = useRef<HTMLDivElement>(null);

  const current = options.find((o) => o.value === value);
  const displayText = current?.label ?? current?.value ?? value;

  /* 打开状态同步 mounted：打开立刻挂上，关闭等动画播完再摘。 */
  useEffect(() => {
    if (open) {
      setMounted(true);
      /* 下一帧再置 visible=true，确保浏览器先以入场前状态渲染一次，
         否则元素一出现就是终态，transition 不会触发。 */
      requestAnimationFrame(() => requestAnimationFrame(() => setVisible(true)));
    } else {
      setVisible(false);
    }
  }, [open]);

  /* 定位：打开时按触发框的视口矩形算，并决定上下方向。 */
  useLayoutEffect(() => {
    if (!open || !triggerRef.current) return;
    const r = triggerRef.current.getBoundingClientRect();
    const spaceBelow = window.innerHeight - r.bottom;
    const spaceAbove = r.top;
    /* 下方放不下（还要留出 max 高度 + 间隙）且上方更宽裕时才向上弹。 */
    const up = spaceBelow < MENU_MAX_HEIGHT + GAP && spaceAbove > spaceBelow;
    const maxHeight = Math.min(MENU_MAX_HEIGHT, Math.max(80, (up ? spaceAbove : spaceBelow) - GAP));
    setOpenUp(up);
    setPos({
      left: r.left,
      top: up ? Math.max(0, r.top - GAP) : r.bottom + GAP,
      width: r.width,
      maxHeight,
    });
  }, [open]);

  /* 点击外部 / 按 Esc / 页面滚动时收起。 */
  useEffect(() => {
    if (!open) return;
    const onPointer = (e: PointerEvent) => {
      const target = e.target as Node;
      if (triggerRef.current?.contains(target)) return;
      if (menuRef.current?.contains(target)) return;
      setOpen(false);
    };
    const onKey = (e: KeyboardEvent) => {
      if (e.key === 'Escape') setOpen(false);
    };
    /* 滚动收起：只认外部容器滚动（页面、抽屉、面板）。浮层自己滚（机型/扩展槽
       列表很长，一打开就要滚）不能收 —— 所以先把浮层的滚动事件挡掉：
       scroll 不冒泡，但捕获阶段会先经过 window，靠 target 判断来源即可。 */
    const onScroll = (e: Event) => {
      const target = e.target as Node;
      if (menuRef.current?.contains(target)) return;
      setOpen(false);
    };
    window.addEventListener('pointerdown', onPointer, true);
    window.addEventListener('keydown', onKey);
    window.addEventListener('scroll', onScroll, true);
    return () => {
      window.removeEventListener('pointerdown', onPointer, true);
      window.removeEventListener('keydown', onKey);
      window.removeEventListener('scroll', onScroll, true);
    };
  }, [open]);

  /* 等浮层真正离开 DOM（收起动画播完）后再置 mounted=false。 */
  useEffect(() => {
    if (open || !mounted) return;
    const t = window.setTimeout(() => setMounted(false), 150);
    return () => window.clearTimeout(t);
  }, [open, mounted]);

  /* 选项按分组切块。group 为空的不显示标题，直接挨着排。 */
  const groups: { title: string | null; items: SlideSelectOption[] }[] = [];
  for (const opt of options) {
    const last = groups[groups.length - 1];
    if (last && (last.title ?? null) === (opt.group ?? null)) {
      last.items.push(opt);
    } else {
      groups.push({ title: opt.group ?? null, items: [opt] });
    }
  }

  const pick = (opt: SlideSelectOption) => {
    if (opt.disabled) return;
    setOpen(false);
    if (opt.value !== value) onChange(opt.value);
  };

  return (
    <span className="slide-select">
      <button
        ref={triggerRef}
        type="button"
        id={id}
        className={`slide-select-trigger ${className}`}
        disabled={disabled}
        aria-label={ariaLabel}
        aria-haspopup="listbox"
        aria-expanded={open}
        title={title}
        style={style}
        onClick={() => {
          if (disabled) return;
          setOpen((v) => !v);
        }}
      >
        <span className="slide-select-text">{displayText}</span>
      </button>

      {mounted && pos && (
        <div
          ref={menuRef}
          className={`slide-select-menu ${openUp ? 'is-up' : 'is-down'} ${visible ? 'is-open' : ''}`}
          role="listbox"
          aria-label={ariaLabel}
          style={{
            left: pos.left,
            top: pos.top,
            width: pos.width,
            maxHeight: pos.maxHeight,
          }}
        >
          {groups.map((g, gi) => (
            <div key={`${g.title ?? ''}-${gi}`} className="slide-select-group">
              {g.title && <div className="slide-select-group-head">{g.title}</div>}
              {g.items.map((opt) => (
                <div
                  key={opt.value}
                  role="option"
                  aria-selected={opt.value === value}
                  aria-disabled={opt.disabled}
                  className={
                    `slide-select-option` +
                    (opt.value === value ? ' is-selected' : '') +
                    (opt.disabled ? ' is-disabled' : '')
                  }
                  title={opt.title}
                  onClick={() => pick(opt)}
                >
                  {opt.label ?? opt.value}
                </div>
              ))}
            </div>
          ))}
        </div>
      )}
    </span>
  );
}
