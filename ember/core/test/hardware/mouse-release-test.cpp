#include <gtest/gtest.h>

#include <array>
#include <cstdint>
#include <vector>

#include "bootstrap/machines/yuxing/yuxing.hpp"
#include "bootstrap/machines/bbg/bbg.hpp"
#include "bootstrap/hardware/mouse-motion.hpp"
#include "contracts/hardware/input-event.hpp"
#include "contracts/hardware/state-stream.hpp"

namespace {
namespace hw = ember::contracts::hardware;

std::vector<std::uint8_t> yuxRom() {
  std::vector<std::uint8_t> rom(1024 * 1024, 0xEA);
  rom[0x7FFC] = 0x00;
  rom[0x7FFD] = 0xFF;
  rom[0x7F00] = 0x4C;  // JMP $FF00
  rom[0x7F01] = 0x00;
  rom[0x7F02] = 0xFF;
  return rom;
}

std::array<unsigned, 3> mousePacket(ember::logic::hardware::MouseYuxing& m) {
  std::array<unsigned, 3> bytes{};
  for (unsigned i = 0; i < 27; ++i) {
    m.write(0);
    m.write(1);
    const unsigned bit = m.read() ^ 1U;
    if (i % 9 >= 1 && i % 9 <= 7) bytes[i / 9] = (bytes[i / 9] << 1) | bit;
  }
  return bytes;
}

TEST(MouseRelease, YuxingLeaveClearsBothButtonsAndDelta) {
  ember::bootstrap::YuxingMachine m(yuxRom());
  m.powerOn();
  hw::MouseInput held;
  held.kind = hw::MouseKind::Down;
  held.buttons = 3;
  held.packetMotion = true;
  m.input(held);
  m.runFrame();
  const auto before = mousePacket(m.mouse());
  ASSERT_EQ(before[0] & 0x30, 0x30U);
  hw::MouseInput leave;
  leave.kind = hw::MouseKind::Leave;
  m.input(leave);
  m.runFrame();
  const auto after = mousePacket(m.mouse());
  EXPECT_EQ(after[0] & 0x30, 0U);
  EXPECT_EQ(after[1] & 0x3F, 0U);
  EXPECT_EQ(after[2] & 0x3F, 0U);
}

TEST(MouseRelease, BbgLeaveReleasesButtonsBeforeNextMove) {
  const auto& variant = ember::bootstrap::BbgVariant::floppyOne();
  ember::bootstrap::BbgMachine machine(variant, std::vector<std::uint8_t>(variant.romSize, 0xEA));
  machine.powerOn();
  auto snapshot = [&] {
    hw::StateWriter writer;
    machine.mouse().saveState(writer);
    return writer.take();
  };
  const auto idle = snapshot();
  hw::MouseInput held;
  held.kind = hw::MouseKind::Down;
  held.buttons = 7;
  machine.input(held);
  ASSERT_NE(snapshot(), idle);
  hw::MouseInput leave;
  leave.kind = hw::MouseKind::Leave;
  machine.input(leave);
  EXPECT_EQ(snapshot(), idle);
}

TEST(MouseRelease, RepeatedLeaveClearsFractionalMotion) {
  ember::bootstrap::hardware::MouseMotion motion;
  hw::MouseInput move;
  move.dx = 0.75;
  move.buttons = 3;
  const auto first = motion.take(move);
  ASSERT_TRUE(first);
  EXPECT_TRUE(first->left && first->right);
  hw::MouseInput leave;
  leave.kind = hw::MouseKind::Leave;
  for (int i = 0; i < 2; ++i) {
    const auto step = motion.take(leave);
    ASSERT_TRUE(step);
    EXPECT_FALSE(step->left || step->right || step->middle);
    EXPECT_EQ(step->dx, 0);
  }
  const auto after = motion.take(move);
  ASSERT_TRUE(after);
  EXPECT_EQ(after->dx, 0);
}
}  // namespace
