/*
 * ------------------------------------------------------------------------
 * 名称：state-stream.hpp
 * 说明：硬件契约：状态流。存档与读档时，各硬件部件把内部状态写成字节流、再从字节流读回。
 * 作者：sungbin
 * 邮箱：sungbin@3578.cn
 * 日期：2026-12-08
 * 备注：整数一律小端；每个部件以一个四字符的段标记开头（stateTag），读档时核对，
 *       字节流与部件对不上（版本不同、顺序错位）时立即报错，不静默读出错位的数据；
 *       读越界、段标记不符、读完后还有多余字节都抛 hardware.stateCorrupt。
 * ------------------------------------------------------------------------
 */

#pragma once

#include <algorithm>
#include <array>
#include <cstddef>
#include <cstdint>
#include <cstring>
#include <span>
#include <string>
#include <type_traits>
#include <utility>
#include <vector>

#include "contracts/hardware/hardware-error.hpp"
#include "shared/errors/core-error.hpp"

namespace ember::contracts::hardware {

/** 把四个字符的名字换成段标记（第一个字符在低字节）。 */
constexpr std::uint32_t stateTag(const char (&name)[5]) {
  return static_cast<std::uint32_t>(static_cast<unsigned char>(name[0])) | (static_cast<std::uint32_t>(static_cast<unsigned char>(name[1])) << 8U) |
         (static_cast<std::uint32_t>(static_cast<unsigned char>(name[2])) << 16U) | (static_cast<std::uint32_t>(static_cast<unsigned char>(name[3])) << 24U);
}

/* 🟢 2026-12-25 第三方审查 P3-13：存档格式版本号。
 *
 * 以前整个存档流只有 4 字符段标记，没有版本字段：存档格式一变（比如某段
 * 元素宽度从 uint32 改成 int64），旧存档在新版本里打开只能靠「段标记不符」
 * 或「存储区大小不符」发现，报的是「存档损坏」——用户第一反应是文件坏了，
 * 会去删掉本来还有救的存档。
 *
 * 现在：每个机型的 saveState() 开头写 4 字节版本号，loadState() 开头先读它
 * 并核对；不符抛 ERROR_STATE_VERSION（与 ERROR_STATE_CORRUPT 分开），
 * 前端可以给出「这是旧版本的存档」这种可执行提示。
 *
 * 放在顶层（机型入口）而不是 StateWriter 构造里：StateWriter 被所有硬件部件
 * 共用（140 处），部件级的流不该带版本号；版本是「整份存档」的属性。 */
inline constexpr std::uint32_t STATE_FORMAT_VERSION = 1;

/** 状态流的写入端。 */
class StateWriter {
 public:
  /** 写一个段标记。 */
  void section(std::uint32_t tag) { u32(tag); }

  void u8(std::uint8_t value) { bytes_.push_back(value); }
  void u16(std::uint16_t value) {
    u8(static_cast<std::uint8_t>(value & 0xFFU));
    u8(static_cast<std::uint8_t>(value >> 8U));
  }
  void u32(std::uint32_t value) {
    u16(static_cast<std::uint16_t>(value & 0xFFFFU));
    u16(static_cast<std::uint16_t>(value >> 16U));
  }
  void u64(std::uint64_t value) {
    u32(static_cast<std::uint32_t>(value & 0xFFFFFFFFU));
    u32(static_cast<std::uint32_t>(value >> 32U));
  }
  void i32(std::int32_t value) { u32(static_cast<std::uint32_t>(value)); }
  void i64(std::int64_t value) { u64(static_cast<std::uint64_t>(value)); }
  void boolean(bool value) { u8(value ? 1 : 0); }
  void f64(double value) {
    std::uint64_t bits = 0;
    std::memcpy(&bits, &value, sizeof(bits));
    u64(bits);
  }

  /** 写定长的字节（读的一方要知道长度）。 */
  void bytes(std::span<const std::uint8_t> data) { bytes_.insert(bytes_.end(), data.begin(), data.end()); }

  /** 写带长度前缀的字节块。 */
  void block(std::span<const std::uint8_t> data) {
    u32(static_cast<std::uint32_t>(data.size()));
    bytes(data);
  }

  /** 写一个字符串（带长度前缀）。 */
  void text(const std::string& value) { block({reinterpret_cast<const std::uint8_t*>(value.data()), value.size()}); }

  [[nodiscard]] const std::vector<std::uint8_t>& data() const { return bytes_; }
  /** 取走写好的字节。 */
  [[nodiscard]] std::vector<std::uint8_t> take() { return std::move(bytes_); }

 private:
  std::vector<std::uint8_t> bytes_;
};

/** 状态流的读取端。 */
class StateReader {
 public:
  explicit StateReader(std::span<const std::uint8_t> data) : data_(data) {}

  /** 读一个段标记并核对，不符抛 hardware.stateCorrupt。 */
  void section(std::uint32_t tag) {
    if (u32() != tag) throw corrupt("状态的段标记不符，存档与当前程序的部件对不上");
  }

  std::uint8_t u8() { return take(1)[0]; }
  std::uint16_t u16() {
    const std::uint16_t low = u8();
    return static_cast<std::uint16_t>(low | (static_cast<std::uint16_t>(u8()) << 8U));
  }
  std::uint32_t u32() {
    const std::uint32_t low = u16();
    return low | (static_cast<std::uint32_t>(u16()) << 16U);
  }
  std::uint64_t u64() {
    const std::uint64_t low = u32();
    return low | (static_cast<std::uint64_t>(u32()) << 32U);
  }
  std::int32_t i32() { return static_cast<std::int32_t>(u32()); }
  std::int64_t i64() { return static_cast<std::int64_t>(u64()); }
  bool boolean() { return u8() != 0; }
  double f64() {
    const std::uint64_t bits = u64();
    double value = 0;
    std::memcpy(&value, &bits, sizeof(value));
    return value;
  }

  /** 读定长的字节到 out。 */
  void bytes(std::span<std::uint8_t> out) {
    const auto source = take(out.size());
    std::copy(source.begin(), source.end(), out.begin());
  }

  /** 读带长度前缀的字节块。 */
  std::vector<std::uint8_t> block() {
    const std::uint32_t size = u32();
    const auto source = take(size);
    return {source.begin(), source.end()};
  }

  /** 读一个字符串。 */
  std::string text() {
    const auto raw = block();
    return {raw.begin(), raw.end()};
  }

  /**
   * 读带长度前缀的字节块填进 target；
   * 长度必须与 target 现在的大小相同，不同说明存档与现在的机器对不上。
   */
  void fillBlock(std::vector<std::uint8_t>& target) {
    const std::uint32_t size = u32();
    if (size != target.size()) throw corrupt("存储区的大小与存档不同，存档与现在的机器对不上");
    bytes(target);
  }

  /** 读一个不超过 limit 的计数，超过说明数据损坏。 */
  std::uint32_t count(std::uint32_t limit) {
    const std::uint32_t value = u32();
    if (value > limit) throw corrupt("状态里的数量超出合理范围");
    return value;
  }

  /* 🔴 2026-12-24 第三方审查 P1-9：先校验、后分配。
     count() 只保证「这个数字不超过上限」，**不保证文件里真有这么多字节**。
     调用方若直接 resize(count(limit)) 再读，一个几百字节的畸形存档
     （段标记 + 数量 0x01000000）就能让进程先分配 64MB/128MB，然后才抛 corrupt。
     这里把顺序固定成唯一写法：先比 remaining()，够了才 resize。

     模板参数 T 只支持 uint32（用 u32() 读）与 int64（用 i64() 读）两种元素类型；
     其它类型编译期报错，避免悄悄走错读写宽度。 */
  template <typename T>
  void fillVector(std::vector<T>& target, std::uint32_t limit) {
    const std::uint32_t n = count(limit);
    if (static_cast<std::size_t>(n) > remaining() / sizeof(T)) {
      throw corrupt("状态里的数据不足以填满这个块");
    }
    target.resize(n);   // 到这里才分配 —— 已确认字节够
    if constexpr (sizeof(T) == 4 && std::is_integral_v<T> && std::is_signed_v<T> == false) {
      for (T& v : target) v = static_cast<T>(u32());
    } else if constexpr (sizeof(T) == 8 && std::is_integral_v<T> && std::is_signed_v<T>) {
      for (T& v : target) v = static_cast<T>(i64());
    } else {
      static_assert(sizeof(T) == 0, "fillVector 只支持 uint32 / int64");
    }
  }

  [[nodiscard]] std::size_t remaining() const { return data_.size() - position_; }

  /** 读完后核对没有多余的字节。 */
  void finish() const {
    if (remaining() != 0) throw corrupt("状态读完后还有多余的字节");
  }

  [[nodiscard]] static shared::CoreError corrupt(const std::string& message) { return shared::CoreError(ERROR_STATE_CORRUPT, message); }

 private:
  std::span<const std::uint8_t> take(std::size_t size) {
    if (size > remaining()) throw corrupt("状态的字节不够，存档不完整");
    const auto part = data_.subspan(position_, size);
    position_ += size;
    return part;
  }

  std::span<const std::uint8_t> data_;
  std::size_t position_{0};
};

/** 写存档头：版本号。各机型 saveState() 开头调用一次。 */
inline void writeStateVersion(StateWriter& out) { out.u32(STATE_FORMAT_VERSION); }

/** 读存档头并核对版本号，不符抛 hardware.stateVersion（不是 stateCorrupt）。 */
inline void readStateVersion(StateReader& in) {
  const std::uint32_t version = in.u32();
  if (version != STATE_FORMAT_VERSION) {
    throw shared::CoreError(
        ERROR_STATE_VERSION,
        "存档格式版本不兼容（存档 v" + std::to_string(version) + "，当前支持 v" + std::to_string(STATE_FORMAT_VERSION) +
            "），请重新存档");
  }
}

}  // namespace ember::contracts::hardware
